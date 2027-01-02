#!/usr/bin/env python3
"""Opens the app's screens in an emulator, takes a picture of each and fails when one crashes.

The app is given a made-up installation, so that it goes past the set-up: nothing in it
runs. What needs the Linux environment (a chat, a terminal, a server) is not tried here.

    scripts/screens.py app-debug.apk pictures/
"""
import gzip
import json
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "io.github.joaodiasleite.argos.dev"
ACTIVITY = PACKAGE + "/dev.argos.spike.AppActivity"
PROJECT = "11111111-1111-4111-8111-111111111111"
CHAT = "22222222-2222-4222-8222-222222222222"
SERVER = "33333333-3333-4333-8333-333333333333"

apk, out = sys.argv[1], Path(sys.argv[2])
out.mkdir(parents=True, exist_ok=True)
problems = []
unnamed = set()


def adb(*args, data=None, check=True, timeout=120):
    done = subprocess.run(["adb", *args], input=data, capture_output=True, timeout=timeout)
    if check and done.returncode:
        raise SystemExit(f"adb {' '.join(args)[:200]}: {done.stderr.decode()} {done.stdout.decode()}")
    return done.stdout


def inside(script, data=None):
    """Runs a script as the app, in its own folder."""
    return adb("shell", f"run-as {PACKAGE} sh -c '{script}'", data=data)


def put(path, text):
    inside(f"mkdir -p {path.rsplit('/', 1)[0]} && cat > {path}", text.encode())


def prefs(name, **values):
    def line(key, value):
        if isinstance(value, bool):
            return f'<boolean name="{key}" value="{str(value).lower()}" />'
        text = value if isinstance(value, str) else json.dumps(value)
        text = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;")
        return f'<string name="{key}">{text}</string>'
    body = "".join(line(k, v) for k, v in values.items())
    put(f"shared_prefs/{name}.xml", f"<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>{body}</map>")


def nodes():
    for _ in range(5):
        adb("shell", "uiautomator dump /sdcard/ui.xml", check=False)
        try:
            return list(ET.fromstring(adb("exec-out", "cat /sdcard/ui.xml", check=False)).iter("node"))
        except ET.ParseError:
            time.sleep(1)
    return []


def look(text):
    """The node that says [text], by its text or by its description."""
    for exact in (True, False):
        for node in nodes():
            for said in (node.get("text", ""), node.get("content-desc", "")):
                if said == text or (not exact and text.lower() in said.lower()):
                    return node
    return None


def middle(node):
    a, b, c, d = map(int, re.findall(r"\d+", node.get("bounds")))
    return (a + c) // 2, (b + d) // 2


def tap(text, scroll=4):
    for turn in range(scroll + 1):
        node = look(text)
        if node is not None:
            x, y = middle(node)
            adb("shell", f"input tap {x} {y}")
            time.sleep(1.2)
            return True
        if turn < scroll:
            adb("shell", "input swipe 500 1500 500 700 300")
            time.sleep(0.6)
    problems.append(f"not found: {text}")
    return False


def hold(text):
    node = look(text)
    if node is None:
        problems.append(f"not found: {text}")
        return False
    x, y = middle(node)
    adb("shell", f"input swipe {x} {y} {x} {y} 900")
    time.sleep(1.2)
    return True


def expect(where, *texts):
    for text in texts:
        if look(text) is None:
            problems.append(f"{where} does not show: {text}")


def back():
    adb("shell", "input keyevent BACK")
    time.sleep(0.9)


def check(name):
    """A picture, whether the app is still there, and what a screen reader could not name."""
    (out / f"{name}.png").write_bytes(adb("exec-out", "screencap -p"))
    crash = adb("logcat", "-d", "-b", "crash").decode(errors="replace")
    if PACKAGE in crash:
        (out / f"{name}-crash.txt").write_text(crash)
        problems.append(f"crash at {name}")
        adb("logcat", "-b", "crash", "-c")
        start()
        return
    shown = nodes()
    if not any(n.get("package") == PACKAGE for n in shown):
        problems.append(f"the app is not on screen at {name}")
    # What it said, for who reads the log and has not the pictures.
    print(f"== {name}", *[t for t in (n.get("text") or n.get("content-desc") for n in shown if n.get("package") == PACKAGE) if t], sep=" | ", flush=True)
    for node in shown:
        if node.get("package") != PACKAGE or node.get("clickable") != "true":
            continue
        if not any(n.get("text") or n.get("content-desc") for n in node.iter("node")):
            unnamed.add(f"{name}: {node.get('class')} {node.get('bounds')}")


def write():
    """Edits the file on screen, README.md, and then the long one, and looks at what was written."""
    shop = "files/rootfs/root/projects/shop/"

    def holds(name, wanted):
        # The file, not what the screen says of it.
        time.sleep(1.5)
        kept = inside(f"cat {shop}{name}").decode()
        if kept != wanted:
            problems.append(f"{name} was not written as it should: {kept[:80]!r}, {len(kept)} for {len(wanted)}")

    if not tap("Edit", 0):
        return
    check("edit")
    adb("shell", "input text New")
    time.sleep(1)
    check("page-edit")  # by this name the log has its picture too
    expect("the editor", "not saved", "Line 1, column 4")
    tap("Save", 0)
    holds("README.md", "New# Shop\n\nA text file.\n")
    if look("not saved") is not None:
        problems.append("the editor says not saved after saving")
    if tap("Find", 0):
        adb("shell", "input text text")
        time.sleep(1)
        check("page-edit-find")
        expect("the search", "1 of 1", "Line 3, column 7")
        tap("Close the search", 0)
    # A chat writes to the file while it is open.
    put(shop + "README.md", "Other\n")
    tap("Undo", 0)
    tap("Save", 0)
    check("edit-changed")
    expect("saving over another's text", "The file changed meanwhile")
    holds("README.md", "Other\n")
    tap("Write over it", 0)
    holds("README.md", "# Shop\n\nA text file.\n")
    tap("Indent", 0)
    tap("Back", 0)
    check("edit-leave")
    expect("leaving", "Save the changes?")
    tap("Discard", 0)
    holds("README.md", "# Shop\n\nA text file.\n")
    check("edit-left")
    tap("Back", 0)
    if tap("cart.js", 0) and tap("Edit", 0):
        check("page-edit-code")
        tap("Back", 0)
        tap("Back", 0)
    if tap("long.yaml", 0) and tap("Edit", 0):
        adb("shell", "input text Z")
        time.sleep(2)
        adb("shell", "input keyevent ENTER")
        time.sleep(2)
        check("edit-long")
        tap("Save", 0)
        holds("long.yaml", "Z\r\n" + LONG)


def start(address=None):
    where = ["-a", "android.intent.action.VIEW", "-d", address] if address else []
    adb("shell", "am", "start", "-W", "-n", ACTIVITY, *where)
    time.sleep(2.5)


def fresh():
    adb("shell", "am", "force-stop", PACKAGE)
    start()


def walk(prefix=""):
    for tab in ("Home", "Chat", "Projects", "Tasks", "Servers", "Settings"):
        if tap(tab, scroll=0):
            check(prefix + tab.lower())


adb("install", "-r", "-g", apk, timeout=300)
adb("shell", "settings put global window_animation_scale 0; settings put global transition_animation_scale 0; "
    "settings put global animator_duration_scale 0; settings put secure immersive_mode_confirmations confirmed")
adb("logcat", "-b", "crash", "-c")
start()
check("onboarding")
expect("the welcome", "Nothing goes through Argos", "Get started")
if look("needs about 1 GB") is not None:
    problems.append("the welcome says there is little room")
adb("shell", "am", "force-stop", PACKAGE)

now = int(time.time() * 1000)
inside("mkdir -p files/rootfs/bin files/rootfs/usr/bin files/rootfs/opt/argos/cli/claude/9.9.9 files/rootfs/root/projects/shop && "
       "cd files/rootfs && touch bin/busybox bin/bash usr/bin/node opt/argos/cli/claude/9.9.9/claude && ln -sfn 9.9.9 opt/argos/cli/claude/current")
put("files/rootfs/root/projects/shop/README.md", "# Shop\n\nA text file.\n")
# Close to the longest that is edited, with the line ends of Windows.
LONG = "".join(f"  value{n}: {n}  # line\r\n" for n in range(3900))
put("files/rootfs/root/projects/shop/long.yaml", LONG)
put("files/rootfs/root/projects/shop/cart.js", "// What is in the basket\nconst DAYS = 7\n\nexport function add(item) {\n  return save('basket', item)\n}\n")
inside("cat > files/rootfs/root/projects/shop/logo.png", Path(__file__).with_name("logo.png").read_bytes()
       if Path(__file__).with_name("logo.png").exists() else b"")
prefs("projects", projects=[
    dict(id="general", name="General", path="/root/work", lastUsed=0),
    dict(id=PROJECT, name="Shop", path="/root/projects/shop", lastUsed=now),
])
prefs("history", chats=[
    dict(id=CHAT, title="Fix the login page", cli="claude", account="default", project=PROJECT, lastUsed=now - 60000, chat=True, tags=["work"]),
    dict(id=CHAT.replace("2", "4"), title="Update the server", cli="claude", account="default", project="general", lastUsed=now - 9000000, chat=True),
])
# There is no git here to ask, so what Home shows is what was seen the last time.
prefs("uncommitted", projects={PROJECT: dict(branch="main", files=3, added=12, deleted=4), "general": dict(files=1)})
prefs("servers", servers=[dict(id=SERVER, name="Web", host="example.com", port=22, user="deploy", useKey=False, favourite=True, notes="Behind the proxy.")])
prefs("tasks", list=[dict(id="t1", text="Call Ana", due=now + 7200000, repeat="None", done=0), dict(id="t2", text="Read the logs", due=0, repeat="None", done=0)])
put(f"files/chats/{CHAT}.json", json.dumps(dict(started=True, mode="Ask", messages=[
    dict(r="User", t="Why does the login fail?"),
    dict(r="Tool", t="Read src/login.ts"),
    dict(r="Assistant", t="The **token** is read too late:\n\n```ts\nconst token = await read() // too late\n```\n\n![The logo](logo.png)\n\n| a | b |\n|---|---|\n| 1 | 2 |"),
    dict(r="Error", t="Something failed"),
])))

# A conversation that a CLI started by hand left in its own folder, as Claude Code writes it.
HAND = CHAT.replace("2", "6")
HAND_FILE = f"files/rootfs/root/.claude/projects/-root-projects-shop/{HAND}.jsonl"
put(HAND_FILE, "".join(json.dumps(line, separators=(",", ":")) + "\n" for line in (
    dict(type="user", uuid="a", cwd="/root/projects/shop", timestamp="2026-05-01T10:00:00.000Z", message=dict(role="user", content="Count the baskets")),
    dict(type="assistant", uuid="b", timestamp="2026-05-01T10:00:05.000Z", message=dict(role="assistant", content=[dict(type="text", text="There are seventeen of them.")])),
)))

inside("mkdir -p files/rootfs/root/projects/shop/.git files/rootfs/root/work/.git")
# An artifact made in a chat of this phone, as the transcript tells it, and two more of the account's list.
LINK = "https://claude.ai/code/artifact/"
put(f"files/rootfs/root/.claude-spike/projects/-root-projects-shop/{CHAT}.jsonl", "".join(json.dumps(x) + "\n" for x in [
    dict(type="assistant", timestamp="2026-05-01T10:00:00.000Z", message=dict(role="assistant", content=[
        dict(type="tool_use", id="toolu_1", name="Artifact", input=dict(file_path="/tmp/sales.html", title="Sales by week"))])),
    dict(type="user", timestamp="2026-05-01T10:00:09.000Z", toolUseResult=dict(url=LINK + "aaaa-1", title="Sales by week"), message=dict(role="user", content=[
        dict(type="tool_result", tool_use_id="toolu_1", content="Published at " + LINK + "aaaa-1")])),
]))
prefs("artifacts", default=dict(at=now - 3600000, list=[
    dict(title="Holiday plan", url=LINK + "bbbb-2", at=now - 7200000, ids=["bbbb-2"]),
    dict(title="Sales by week", url=LINK + "aaaa-1", at=now - 90000000, ids=["aaaa-1"]),
    dict(title="Kitchen measurements", url=LINK + "cccc-3", at=now - 900000000, ids=["cccc-3"]),
]))
fresh()
adb("shell", "input swipe 500 1500 500 700 300")  # the section is at the end of what fits
time.sleep(0.6)
expect("home", "Uncommitted changes", "3 files · main", "+12", "−4", "1 file")
if tap("3 files · main"):
    check("home-changes")
    expect("the changes opened from Home", "Changes", "Shop")
    back()
walk()
tap("Chat", 0)
if hold("Fix the login page"):
    check("peek")
    expect("peek", "Why does the login fail?")
    if tap("Tags", 0):
        check("tags")
        back()  # to the chat's sheet, and then out of it
    back()
if hold("Count the baskets"):
    check("peek-by-hand")
    expect("the chat started by hand", "There are seventeen of them.")
    back()
if tap("Search the chats", 0):
    adb("shell", "input text seventeen")
    time.sleep(3)
    check("search")
    expect("the search in the terminals", "Count the baskets", "There are seventeen of them.")
    adb("shell", "input keyevent " + " ".join(["DEL"] * len("seventeen")))
    time.sleep(1)
    back()  # the keyboard
    tap("Chat", 0)
if tap("work", 0):
    check("tagged")
    if look("Update the server") is not None:
        problems.append("the tag does not pick")
    tap("work", 0)
if tap("Fix the login page"):
    check("conversation")
    if tap("attach a file", 0):
        check("attach")
        back()
    back()
start(f"argos://project/{PROJECT}")
check("project")
if tap("Artifacts 1", 0):
    check("page-project-artifacts")
    expect("the artifacts of a project", "Sales by week", "Fix the login page")
    if tap("Options of Sales by week", 0):
        check("artifact-menu")
        expect("the options of an artifact", "Open in the browser", "Copy the link")
        tap("Go to the chat", 0)
        expect("the chat an artifact is from", "Why does the login fail?")
fresh()
if tap("Projects", 0) and tap("Artifacts", 0):
    check("page-artifacts")
    expect("every artifact", "Holiday plan", "Not from a chat on this phone", "Shop · Fix the login page", "Kitchen measurements", "Open the gallery")
    if tap("Search artifacts", 0):
        adb("shell", "input text holiday")
        time.sleep(1)
        if look("Kitchen measurements") is not None:
            problems.append("the search of the artifacts does not pick")
start(f"argos://project/{PROJECT}")
if tap("More", 0):
    check("project-menu")
    if tap("Files", 0):
        check("files")
        if tap("README.md", 0):
            check("read")
            write()
start(f"argos://project/{PROJECT}")
if tap("More", 0) and tap("MCP and permissions", 0):
    check("reach")
    if tap("Add a rule"):
        check("rule")
        if tap("Bash(npm test *)", 0):
            adb("shell", "input text WebFetch")
            time.sleep(1)
            tap("Save", 0)
            check("rule-added")
            kept = inside("cat files/rootfs/root/projects/shop/.claude/settings.local.json").decode()
            if json.loads(kept)["permissions"]["allow"] != ["WebFetch"]:
                problems.append("the rule was not written: " + kept)
    if tap("Add a server"):
        check("mcp-add")
start(f"argos://server/{SERVER}")
check("server")
if tap("Files", 0):
    # Nothing answers here: that it is said, and that the way back is there.
    time.sleep(6)
    check("server-files")
    expect("the files of a server", "Files", "Web", "Look again")
    back()
fresh()
if tap("Tasks", 0) and tap("Call Ana", 0):
    check("task")
for section in ("General", "System"):
    fresh()
    if tap("Settings", 0) and tap(section, 0):
        check("settings-" + section.lower())
        for turn in range(3):
            adb("shell", "input swipe 500 1700 500 500 300")
            time.sleep(0.8)
            check(f"settings-{section.lower()}-{turn + 2}")

fresh()
if tap("Settings", 0) and tap("System", 0) and tap("Automatic backup"):
    check("auto-backup")



def pick(*steps):
    """Goes through the phone's own file picker."""
    time.sleep(2)
    for step in steps:
        if not tap(step, 2):
            print("== picker", *[n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")], sep=" | ")
            return False
    time.sleep(2)
    return True


# The limits of the plans: what each CLI last said, with the other two made up as installed for this alone.
def limit(minutes, used, left, group="", at=0):
    return dict(minutes=minutes, used=used, resetsAt=now + left * 60000, group=group, at=at)


adb("shell", "am", "force-stop", PACKAGE)
now = int(time.time() * 1000)
inside("cd files/rootfs/opt/argos/cli && mkdir -p codex/bin gemini/.local/bin && touch codex/bin/codex gemini/.local/bin/agy")
put("files/rootfs/opt/argos/cli/codex/lib/node_modules/@openai/codex/package.json", json.dumps(dict(version="9.9.9")))
prefs("usage", **{
    "default": dict(at=now - 1800000, windows=[limit(300, 62, 170), limit(10080, 41, 4000)]),
    "default-codex": dict(at=now - 60000, windows=[limit(300, 18, 105), limit(10080, 93, 2000)]),
    "default-gemini": dict(at=now - 60000, windows=[
        limit(300, 35, -20, "Gemini Models"), limit(10080, 12, 5000, "Gemini Models"),
        limit(300, 0, 300, "Claude and GPT models"), limit(10080, 0, 10080, "Claude and GPT models")]),
})
start()
if tap("Limits", 0):
    check("page-limits")  # by this name the log has its picture too
    expect("the limits", "Codex: at this pace, the week runs out", "Claude Code", "62%", "At this pace, it runs out", "Lasts until it renews")
    for turn in range(3):
        adb("shell", "input swipe 500 1700 500 500 300")
        time.sleep(0.8)
    check("page-limits-end")
    expect("the end of the limits", "Antigravity", "It has renewed since", "Not used yet", "The line on each bar")
    back()
if tap("Settings", 0) and tap("General", 0):
    expect("the settings", "Limits", "Codex: at this pace")
adb("shell", "am", "force-stop", PACKAGE)
inside("rm -rf files/rootfs/opt/argos/cli/codex files/rootfs/opt/argos/cli/gemini shared_prefs/usage.xml")

# A file of the desktop, with one conversation: brought in by the phone's file picker, as a person would.
SESSION = "55555555-5555-4555-8555-555555555555"
said = [
    dict(type="user", uuid="a", parentUuid=None, cwd="C:\\Users\\me\\Shop", sessionId=SESSION, timestamp="2026-05-01T10:00:00.000Z",
         message=dict(role="user", content="What did we decide about the basket?")),
    dict(type="assistant", uuid="b", parentUuid="a", cwd="C:\\Users\\me\\Shop", sessionId=SESSION, timestamp="2026-05-01T10:00:09.000Z",
         message=dict(role="assistant", content=[dict(type="text", text="That it is kept for a week.")])),
]
lines = [
    dict(format="argos-profile", version=1, home="C:\\Users\\me", userData="C:\\x", platform="win32"),
    dict(type="profile", sshHosts=[], json={}),
    dict(type="chat", record=dict(id=CHAT, name="The basket", claudeSessionId=SESSION)),
    dict(type="project", index=0, sourceId="default", provider="claude", kind="local", realPath="C:\\Users\\me\\Shop", encodedDir="C--Users-me-Shop", files=1, transcripts=1),
    dict(type="file", project=0, rel=SESSION + ".jsonl", text="".join(json.dumps(x) + "\n" for x in said)),
]
bundle = out / "sample.argos"
bundle.write_bytes(gzip.compress("".join(json.dumps(x, separators=(",", ":")) + "\n" for x in lines).encode()))
adb("push", str(bundle), "/sdcard/Download/sample.argos")
adb("shell", "mkdir -p /sdcard/Documents/Backups")
adb("shell", "content call --uri content://media --method scan_volume --arg external_primary", check=False)
fresh()
if tap("Settings", 0) and tap("System", 0) and tap("Import from Argos") and pick("sample.argos"):
    check("import")
    if tap("Shop", 0) and tap("Import"):
        time.sleep(2)
        check("imported")
        place = f"files/rootfs/root/.claude-spike/projects/-root-projects-shop/{SESSION}.jsonl"
        kept = [json.loads(x) for x in inside(f"cat {place}").decode().splitlines()]
        if [x["cwd"] for x in kept] != ["/root/projects/shop"] * 2:
            problems.append("the conversation was not written as this phone's")
        fresh()
        if tap("Chat", 0) and tap("The basket"):
            check("imported-chat")
            expect("the imported conversation", "That it is kept for a week.")

# A backup by itself, run at once by the phone's own scheduler.
fresh()
if tap("Settings", 0) and tap("System", 0) and tap("Automatic backup") and tap("Daily", 0) and tap("Choose a folder", 0):
    if pick("Documents", "Backups", "USE THIS FOLDER", "ALLOW"):
        check("auto-backup-folder")
        if tap("Save", 1):
            adb("shell", f"cmd jobscheduler run -f {PACKAGE} 7101")
            time.sleep(5)
            made = adb("shell", "ls -l /sdcard/Documents/Backups").decode()
            print("== backups |", made)
            if "argos-auto-" not in made:
                problems.append("no automatic backup was made")

# After a crash: Home tells of it, and the report has no key and no address in it.
put("files/last-failure.txt", "Crash on thread main\njava.lang.IllegalStateException: ana@example.com sk-ant-0123456789abcdef0123\n")
fresh()
expect("home after a crash", "Argos closed because of an error")
if tap("Report a problem", 0):
    check("report")
    expect("the report", "IllegalStateException", "[address]", "Android 14")
    if look("ana@example") is not None or look("sk-ant") is not None:
        problems.append("the report shows a key or an address")
fresh()
if tap("Settings", 0) and tap("System", 0) and tap("Report a problem", 6):
    check("report-settings")

# The first steps, as they are after the first installation.
adb("shell", "am", "force-stop", PACKAGE)
prefs("settings", guide=True)
start()
time.sleep(4)  # who is signed in is asked first
check("guide")
expect("the first steps", "First steps", "With your Claude account", "With your ChatGPT account", "about 420 MB")
if look("Sign in to Claude Code") is not None:
    problems.append("Home asks twice for the sign-in")
if tap("Skip", 0):
    if look("First steps") is not None:
        problems.append("the first steps do not go away")
    expect("home without the first steps", "Sign in to Claude Code")

adb("shell", "settings put system font_scale 1.6")
fresh()
walk("large-")
adb("shell", "settings put system font_scale 1.0; wm size 2560x1600; wm density 240")
fresh()
walk("tablet-")
tap("Chat", 0)
if tap("Fix the login page", 0):
    check("tablet-conversation")
    # The list beside what was opened from it.
    expect("tablet-conversation", "Something failed", "Update the server", "Settings")

adb("shell", "wm size reset; wm density reset")

# The pictures of the page and of the README (docs/pictures), with content made up for them.
adb("shell", "am", "force-stop", PACKAGE)
# Or what the CLIs have, the conversation imported above too, would be in the list.
inside("rm -rf files/rootfs/root/.claude files/rootfs/root/.claude-spike/projects")
now = int(time.time() * 1000)
prefs("settings", guide=True, themeMode="dark")
prefs("projects", projects=[
    dict(id="general", name="General", path="/root/work", lastUsed=now - 90000000),
    dict(id=PROJECT, name="Recipes", path="/root/projects/shop", lastUsed=now),
])
prefs("history", chats=[
    dict(id=CHAT, title="Search misses words with accents", cli="claude", account="default", project=PROJECT, lastUsed=now - 60000, chat=True, tags=["website"]),
    dict(id=CHAT.replace("2", "4"), title="Dinner for four", cli="claude", account="default", project="general", lastUsed=now - 9000000, chat=True),
    dict(id=CHAT.replace("2", "6"), title="Why is the backup slow?", cli="codex", account="default-codex", project="general", lastUsed=now - 90000000),
])
prefs("servers", servers=[
    dict(id=SERVER, name="Website", host="web.example.com", port=22, user="deploy", useKey=True, favourite=True, notes=""),
    dict(id=SERVER.replace("3", "7"), name="Database", host="db.example.com", port=22, user="ops", useKey=True, notes=""),
    dict(id=SERVER.replace("3", "8"), name="Home backup", host="192.0.2.20", port=22, user="me", useKey=False, notes=""),
])
prefs("tasks", list=[
    dict(id="t1", text="Call Ana about the photos", due=now + 7200000, repeat="None", done=0),
    dict(id="t2", text="Renew the domain", due=now + 180000000, repeat="None", done=0),
    dict(id="t3", text="Water the plants", due=now + 90000000, repeat="Weekly", done=0),
    dict(id="t4", text="Add a page for desserts", due=0, repeat="None", done=0),
])
put(f"files/chats/{CHAT}.json", json.dumps(dict(started=True, mode="Ask", messages=[
    dict(r="User", t="The search on the recipes page misses words with accents. Can you fix it?"),
    dict(r="Tool", t="Read src/search.js"),
    dict(r="Tool", t="Edit src/search.js"),
    dict(r="Assistant", t="It compared the letters as they were typed, so **acucar** never found **açúcar**. Both sides now lose their accents first:\n\n```js\nconst plain = (text) => text\n  .normalize('NFD')\n  .replace(/\\p{M}/gu, '')\n  .toLowerCase()\n```\n\nI tried it on your 12 recipes, and each is found with and without accents."),
    dict(r="User", t="Great. Is there a test for it?"),
    dict(r="Tool", t="Write test/search.test.js"),
    dict(r="Assistant", t="There is now, in `test/search.test.js`: three words with accents and one without. All four pass."),
])))
adb("shell", "settings put global sysui_demo_allowed 1")
for what in ("enter", "clock -e hhmm 0930", "battery -e level 100 -e plugged false", "network -e wifi show -e level 4", "network -e mobile hide", "notifications -e visible false"):
    adb("shell", f"am broadcast -a com.android.systemui.demo -e command {what}", check=False)
start()
time.sleep(4)
check("page-guide")
for tab in ("Tasks", "Servers"):
    if tap(tab, 0):
        check("page-" + tab.lower())
if tap("Chat", 0):
    check("page-chats")
    if tap("Search misses words", 0):
        check("page-chat")
adb("shell", "am broadcast -a com.android.systemui.demo -e command exit", check=False)
print("without a name for a screen reader:", *sorted(unnamed), sep="\n  ")
if problems:
    raise SystemExit("\n".join(["problems:"] + problems))
print("every screen opened")
