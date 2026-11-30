#!/usr/bin/env python3
"""Generate Bada App Clip association and a credential-safe fallback page.

Purpose: deployment half of the native App Clip, using Apple's AASA schema.
Invocation: pass the real team/bundle/store identity, HTTPS base URL and output directory.
Contract: validate before writing; no secrets, analytics, uploads or live server changes.
Verification: argument/schema/output checks; Apple association and signed launch are separate gates.
"""

import argparse
import base64
import hashlib
import html
import json
from pathlib import Path
import re
from urllib.parse import urlsplit


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--team-id", required=True)
    parser.add_argument("--bundle-id", required=True)
    parser.add_argument("--app-store-id", required=True)
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--output-dir", required=True, type=Path)
    args = parser.parse_args()
    url = urlsplit(args.base_url)
    valid = (
        re.fullmatch(r"[A-Z0-9]{10}", args.team_id)
        and re.fullmatch(r"[A-Za-z][A-Za-z0-9-]*(?:\.[A-Za-z][A-Za-z0-9-]*)+", args.bundle_id)
        and args.app_store_id.isascii()
        and args.app_store_id.isdecimal()
        and url.scheme == "https"
        and url.hostname
        and re.fullmatch(r"[a-zA-Z0-9.-]+", url.hostname)
        and not url.username
        and not url.password
        and url.port in (None, 443)
        and not url.query
        and not url.fragment
        and re.fullmatch(r"/[A-Za-z0-9/_-]+", url.path)
    )
    if not valid:
        parser.error("Use a real team/bundle/store identity and a query-free HTTPS origin/path.")
    parent = f"{args.team_id}.{args.bundle_id}"
    association = {
        "appclips": {"apps": [parent + ".Clip"]},
        "applinks": {"details": [{"appIDs": [parent], "components": [{"/": url.path}]}]},
    }
    clean_url = json.dumps(url.path)
    script = f"history.replaceState(null, '', {clean_url});"
    digest = base64.b64encode(hashlib.sha256(script.encode()).digest()).decode()
    policy = f"default-src 'none'; script-src 'sha256-{digest}'; base-uri 'none'; form-action 'none'"
    metadata = f"app-id={args.app_store_id}, app-clip-bundle-id={args.bundle_id}.Clip"
    page = (
        '<!doctype html><html lang="en"><head><meta charset="utf-8">'
        '<meta name="viewport" content="width=device-width,initial-scale=1">'
        '<meta name="referrer" content="no-referrer">'
        f'<meta http-equiv="Content-Security-Policy" content="{html.escape(policy, quote=True)}">'
        f'<meta name="apple-itunes-app" content="{html.escape(metadata, quote=True)}">'
        '<title>Send with Bada</title></head><body><h1>Send with Bada</h1>'
        '<p>Open the Bada App Clip card to choose photos and videos for the Android phone.</p>'
        '<p>If the invitation expired, start Receive from iPhone on Android and tap or scan again.</p>'
        f'<p><a rel="noreferrer" href="https://apps.apple.com/app/id{args.app_store_id}">Get Bada</a></p>'
        f'<script>{script}</script></body></html>\n'
    )
    output = args.output_dir.resolve()
    aasa = output / ".well-known/apple-app-site-association"
    aasa.parent.mkdir(parents=True, exist_ok=True)
    aasa.write_text(json.dumps(association, indent=2) + "\n")
    target = output / url.path.lstrip("/") / "index.html"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(page)
    instructions = (
        f"Serve {args.base_url} from {target}, without a redirect.\n"
        f"Serve https://{url.hostname}/.well-known/apple-app-site-association from {aasa}, "
        "with application/json and without a redirect.\n"
        "For the invitation response set Referrer-Policy: no-referrer and Cache-Control: no-store.\n"
        "Do not retain invitation query strings in origin, proxy, CDN, analytics or error logs.\n"
        "Use the same URL/domain/identity in both iOS targets and the Android build property.\n"
        "Configure the matching App Store Connect experience before release.\n"
    )
    (output / "HOSTING.txt").write_text(instructions)
    assert json.loads(aasa.read_text()) == association
    assert target.read_text() == page
    print(instructions, end="")


if __name__ == "__main__":
    main()
