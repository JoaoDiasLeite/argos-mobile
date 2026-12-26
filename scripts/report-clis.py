#!/usr/bin/env python3
"""Opens an issue for each CLI that stopped working on Alpine, and closes it when it works again.

    scripts/report-clis.py results/    # results/<cli>/outcome.txt and results/<cli>/check-result.txt
"""
import json
import os
import subprocess
import sys
from pathlib import Path

NAMES = {"claude": "Claude Code", "codex": "Codex", "gemini": "Antigravity"}
repo, run = os.environ["GITHUB_REPOSITORY"], os.environ["RUN_URL"]


def api(path, method="GET", **data):
    done = subprocess.run(["gh", "api", "-X", method, f"repos/{repo}/{path}", *(["--input", "-"] if data else [])],
                          input=json.dumps(data) if data else None, capture_output=True, text=True)
    if done.returncode:
        raise SystemExit(f"{method} {path}: {done.stderr}")
    return json.loads(done.stdout or "null")


def text(file):
    return file.read_text(errors="replace").strip() if file.exists() else ""


# Only its own: anyone may open an issue with the same title.
mine = {i["title"]: i for i in api("issues?state=open&creator=github-actions%5Bbot%5D&per_page=100") if "pull_request" not in i}
for cli, name in NAMES.items():
    folder = Path(sys.argv[1]) / cli
    outcome, said = text(folder / "outcome.txt"), text(folder / "check-result.txt")
    title = f"{name} no longer works as Argos installs it"
    issue = mine.get(title)
    print(name, outcome or "no result", "| issue", issue["number"] if issue else "none")
    if outcome == "success":
        if issue:
            api(f"issues/{issue['number']}/comments", "POST", body=f"{name} works again: {said[:200]}\n\n{run}")
            api(f"issues/{issue['number']}", "PATCH", state="closed")
    elif outcome == "failure" and not issue:
        api("issues", "POST", title=title,
            body=f"The daily check installed {name} on Alpine, as the app does, twice, and it failed both times:\n\n"
                 f"```\n{said[:3000]}\n```\n\n{run}\n\nThis closes by itself on the day it works again.")
