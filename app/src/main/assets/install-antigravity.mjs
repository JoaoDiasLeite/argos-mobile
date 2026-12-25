// Fetches the official Antigravity CLI for Linux and puts it, unmodified, where
// Google's installer would. That installer stops on Alpine, and rightly so: the
// program needs glibc, and since 1.6 Alpine's stand-in for it (gcompat) lacks
// functions the program asks for. So glibc itself is put beside Alpine's own
// library, from Ubuntu's package, in the folder only glibc programs look in.
import { createReadStream, createWriteStream, existsSync, mkdirSync, readdirSync, renameSync, chmodSync, copyFileSync, lstatSync, rmSync, statSync, symlinkSync, writeFileSync } from 'node:fs'
import { createHash } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { dirname } from 'node:path'
import { Readable } from 'node:stream'
import { pipeline } from 'node:stream/promises'
import { zstdDecompressSync } from 'node:zlib'

const arm = process.arch === 'arm64'
const home = '/opt/argos/cli/gemini'
const triplet = arm ? 'aarch64-linux-gnu' : 'x86_64-linux-gnu'
const loader = arm ? '/lib/ld-linux-aarch64.so.1' : '/lib64/ld-linux-x86-64.so.2'

// Ubuntu 24.04 as released: this file stays at this address while 24.04 lives.
const glibc = arm
  ? { url: 'https://ports.ubuntu.com/ubuntu-ports/pool/main/g/glibc/libc6_2.39-0ubuntu8_arm64.deb', sha256: '04d7cb73e608b41713b63ef915577f7f5d75e95b1b33174e82e05687fdb6cfaf' }
  : { url: 'https://archive.ubuntu.com/ubuntu/pool/main/g/glibc/libc6_2.39-0ubuntu8_amd64.deb', sha256: 'af36c7ac770770fe3d3c10e85d6bc538e76e57570ba7db7d397fb9f654783ef3' }
const manifest = `https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/linux_${arm ? 'arm64' : 'amd64'}.json`

async function get(url) {
  const res = await fetch(url)
  if (!res.ok) throw new Error(`HTTP ${res.status} from ${url}`)
  return res
}

async function digest(kind, file) {
  const hash = createHash(kind)
  await pipeline(createReadStream(file), hash)
  return hash.digest('hex')
}

/** The member of a .deb (an ar archive) whose name starts with [name]. */
function member(deb, name) {
  for (let at = 8; at + 60 <= deb.length;) {
    const size = parseInt(deb.toString('latin1', at + 48, at + 58), 10)
    if (deb.toString('latin1', at, at + 16).startsWith(name)) return deb.subarray(at + 60, at + 60 + size)
    at += 60 + size + (size % 2)
  }
  throw new Error(`no ${name} in the package`)
}

const staging = `${home}/staging`
rmSync(staging, { recursive: true, force: true })
mkdirSync(staging, { recursive: true })
try {
  console.log('GET glibc')
  const deb = Buffer.from(await (await get(glibc.url)).arrayBuffer())
  if (createHash('sha256').update(deb).digest('hex') !== glibc.sha256) throw new Error('glibc is not the file expected')
  writeFileSync(`${staging}/libc.tar`, zstdDecompressSync(member(deb, 'data.tar.zst')))
  mkdirSync(`${staging}/libc`)
  execFileSync('tar', ['xf', `${staging}/libc.tar`, '-C', `${staging}/libc`], { stdio: 'inherit' })

  const { version, url, sha512 } = await (await get(manifest)).json()
  if (!/^https:\/\//.test(url ?? '') || !/^[0-9a-f]{128}$/.test(sha512 ?? '')) throw new Error('the list of versions cannot be read')
  console.log(`GET Antigravity ${version}`)
  const pack = `${staging}/agy.tar.gz`
  await pipeline(Readable.fromWeb((await get(url)).body), createWriteStream(pack))
  console.log(`downloaded ${statSync(pack).size} bytes`)
  if (await digest('sha512', pack) !== sha512) throw new Error('Antigravity does not match its checksum')
  console.log('checksum matches')
  execFileSync('tar', ['xzf', pack, '-C', staging, 'antigravity'], { stdio: 'inherit' })

  // Both are here and whole. gcompat owns the loader's name, so it goes first.
  if (existsSync('/lib/libgcompat.so.0')) {
    try {
      execFileSync('apk', ['del', 'gcompat'], { stdio: 'inherit' })
    } catch (e) {
      // apk also fails for what another package left undone, with gcompat gone all the same.
      console.log(`apk: ${e.message}`)
    }
  }
  const from = `${staging}/libc/usr/lib/${triplet}`
  const to = `/lib/${triplet}`
  mkdirSync(to, { recursive: true })
  for (const name of readdirSync(from)) {
    if (!name.includes('.so') || !lstatSync(`${from}/${name}`).isFile()) continue
    // Never written over in place: a program that runs has it open.
    copyFileSync(`${from}/${name}`, `${to}/${name}.new`)
    chmodSync(`${to}/${name}.new`, 0o755)
    renameSync(`${to}/${name}.new`, `${to}/${name}`)
  }
  mkdirSync(dirname(loader), { recursive: true })
  rmSync(loader, { force: true })
  symlinkSync(`/lib/${triplet}/${loader.split('/').pop()}`, loader)

  mkdirSync(`${home}/.local/bin`, { recursive: true })
  chmodSync(`${staging}/antigravity`, 0o755)
  renameSync(`${staging}/antigravity`, `${home}/.local/bin/agy`)
  console.log(`installed: Antigravity ${version}`)
} finally {
  rmSync(staging, { recursive: true, force: true })
}
