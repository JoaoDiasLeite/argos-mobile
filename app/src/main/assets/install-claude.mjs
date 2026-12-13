// Spike 2: fetch the official Claude Code package for linux-arm64-musl from the
// npm registry, check it against the registry's integrity hash and unpack it,
// unmodified, to /opt/argos/cli/claude/<version>/.
import { createWriteStream, existsSync, mkdirSync, rmSync, statSync, symlinkSync } from 'node:fs'
import { createHash } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { Readable } from 'node:stream'
import { pipeline } from 'node:stream/promises'

const pkg = '@anthropic-ai/claude-code-linux-arm64-musl'
const prefix = process.env.ARGOS_PREFIX ?? '/opt/argos'
const base = `${prefix}/cli/claude`

const meta = await (await fetch(`https://registry.npmjs.org/${pkg}/latest`)).json()
const { version, dist } = meta
console.log(`version ${version}`)
const dir = `${base}/${version}`

if (existsSync(`${dir}/claude`)) {
  console.log('already installed')
} else {
  mkdirSync(base, { recursive: true })
  const tgz = `${base}/download.tgz`
  console.log(`GET ${dist.tarball}`)
  const res = await fetch(dist.tarball)
  if (!res.ok) throw new Error(`HTTP ${res.status}`)
  const hash = createHash('sha512')
  await pipeline(
    Readable.fromWeb(res.body),
    async function* (source) {
      for await (const chunk of source) {
        hash.update(chunk)
        yield chunk
      }
    },
    createWriteStream(tgz),
  )
  console.log(`downloaded ${statSync(tgz).size} bytes`)
  if (`sha512-${hash.digest('base64')}` !== dist.integrity) {
    rmSync(tgz)
    console.error('integrity does not match the registry')
    process.exit(1)
  }
  console.log('integrity matches the registry')
  rmSync(dir, { recursive: true, force: true })
  mkdirSync(dir, { recursive: true })
  execFileSync('tar', ['xzf', tgz, '-C', dir, '--strip-components=1'], { stdio: 'inherit' })
  rmSync(tgz)
}
rmSync(`${base}/current`, { force: true })
symlinkSync(version, `${base}/current`)
console.log(`installed: ${dir}/claude, ${statSync(`${dir}/claude`).size} bytes`)
