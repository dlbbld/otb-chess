# OTB Chess — Server Setup (iMac)

How the public server at **https://play.otb-chess.app** was set up on the iMac. The installation was
done manually (trial and error), not scripted; this is the reproducible record. The repeatable
*deployment* pieces (launchd plists, installer) live in [`deploy/`](deploy/); this file is the
end-to-end story including the one-off and browser steps.

```
Internet → Cloudflare (TLS, WAF/rate-limit, [Access]) → Cloudflare Tunnel (cloudflared, outbound only)
        → Caddy (127.0.0.1:9000, single origin) → Java app (127.0.0.1:8080 HTTP + :8081 WebSocket)
```

Host: macOS (Apple Silicon), user **`chess-server`**, repo at
`/Users/chess-server/Claude/otb-chess`. Cloudflare account: `otbchessmail@gmail.com`,
domain `otb-chess.app`, GitHub: `dlbbld`.

---

## 1. Prerequisites already on the machine

Git, Temurin **JDK 17**, **Maven 3.9**, **Node** (for the Playwright e2e). Verify:

```bash
git --version; java -version; mvn -v | head -1; node -v
```

**Homebrew gotcha:** Homebrew on this Mac is installed under a *different* user account (`ahmed`),
so `brew install` fails for `chess-server` (`/opt/homebrew` not writable) and taking ownership would
break it for the other user. → We install the few needed CLIs as **per-user binaries** instead (§2).

## 2. Per-user CLIs → `~/.local/bin`

Put a user-local bin on `PATH`:

```bash
mkdir -p ~/.local/bin
printf '\n# user-local bin\nexport PATH="$HOME/.local/bin:$PATH"\n' >> ~/.zprofile
export PATH="$HOME/.local/bin:$PATH"
```

Install the official precompiled binaries (Apple Silicon / arm64):

```bash
# GitHub CLI (gh) — from https://github.com/cli/cli/releases (macOS arm64 .zip)
#   unzip and copy bin/gh to ~/.local/bin/gh

# Caddy
curl -L "https://caddyserver.com/api/download?os=darwin&arch=arm64" -o ~/.local/bin/caddy
chmod +x ~/.local/bin/caddy

# cloudflared — from https://github.com/cloudflare/cloudflared/releases
#   download cloudflared-darwin-arm64.tgz, tar xzf, move cloudflared to ~/.local/bin/cloudflared
```

Verify: `gh --version && caddy version && cloudflared --version`.

## 3. GitHub auth + clone (private repo)

```bash
gh auth login            # GitHub.com → HTTPS → "Login with a web browser" (device code)
gh auth setup-git        # make git use gh's credentials
git config --global user.name  "Daniel Bächli"
git config --global user.email "62600114+dlbbld@users.noreply.github.com"

cd /Users/chess-server/Claude
gh repo clone dlbbld/otb-chess -- --branch publish-server-beta
```

## 4. Build the app

```bash
cd /Users/chess-server/Claude/otb-chess
mvn -DskipTests package      # -> target/otb-chess.jar (+ target/lib/)
```

The app binds **127.0.0.1 only** by default (`OTB_BIND_HOST`), ports `OTB_HTTP_PORT=8080` /
`OTB_WS_PORT=8081`. Static files are served with `Cache-Control: no-store` (see §9).

## 5. Caddy — single origin

[`Caddyfile`](Caddyfile) listens on `:9000` bound to loopback and reverse-proxies static → `:8080`
and `/ws` → `:8081`. Local check (dev/prod parity):

```bash
java -jar target/otb-chess.jar &                 # app on 127.0.0.1:8080/8081
caddy run --config Caddyfile                      # origin on http://localhost:9000
node tools/smoke-ws.mjs ws://localhost:9000       # -> "OK: gameCreated ..."
```

## 6. Cloudflare — DNS + Tunnel  (browser + CLI)

Prereq: the domain **`otb-chess.app`** is added to the Cloudflare account.

```bash
cloudflared tunnel login          # browser opens -> AUTHORIZE the otb-chess.app zone (writes ~/.cloudflared/cert.pem)
cloudflared tunnel create otb-chess   # writes ~/.cloudflared/<TUNNEL_ID>.json
```

Create `~/.cloudflared/config.yml`:

```yaml
tunnel: <TUNNEL_ID>
credentials-file: /Users/chess-server/.cloudflared/<TUNNEL_ID>.json
ingress:
  - hostname: play.otb-chess.app
    service: http://127.0.0.1:9000
  - service: http_status:404
```

```bash
cloudflared tunnel route dns otb-chess play.otb-chess.app   # creates the CNAME
cloudflared tunnel run otb-chess                            # foreground test; later run via launchd (§10)
```

## 7. Cloudflare — Access (optional private gate)  (browser)

Used during the private beta; **removed** to go public. To re-enable a private gate:

1. **[one.dash.cloudflare.com](https://one.dash.cloudflare.com)** → complete Zero Trust onboarding
   (team name, **Free** plan; a payment method is required even for Free).
2. **Access controls → Applications → Add an application → Self-hosted.**
   - Name `OTB Chess Beta`; public hostname subdomain `play`, domain `otb-chess.app`.
   - Add a policy: Action **Allow**, Include → **Emails** → the invited addresses.
   - Login method: **One-time PIN** (email) is on by default — no identity provider needed.

**To go public:** Access controls → Applications → `OTB Chess Beta` → **⋯ → Delete**. The site then
serves with no login. (Re-create the application to re-gate.)

## 8. Cloudflare — rate limiting  (browser)

Zone-level (NOT the account-level WAF, which is a paid add-on):

1. Cloudflare dashboard → select the **`otb-chess.app`** domain → **Security → WAF → Rate limiting rules → Create**.
2. Match: field **URI Path** · **starts with** · `/`  (Free plan exposes no Hostname field; the zone
   only serves this app, so matching all paths is fine).
3. When rate exceeds **10,000 requests / 10 seconds**, characteristic **IP**, action **Block** for 10s.
   (Started at 100; raised to 10,000 so normal bursts / test runs from one IP aren't throttled.)

## 9. Cloudflare — caching gotcha (important)

Cloudflare edge-caches static `.js`/`.css`/`.html` by default, so deployed client changes were
silently served stale. Fixed by having the origin send **`Cache-Control: no-store`** on static
responses (`StaticFileHandler`) **plus a one-time** Cloudflare **Caching → Configuration →
Purge Everything**. If a deploy ever looks stale again: load `…/js/app.js?v=<random>` (cache-buster)
to confirm the origin is fresh, then Purge Everything.

## 10. Run as services (launchd) + never sleep

```bash
cd /Users/chess-server/Claude/otb-chess
sudo deploy/install-launchd.sh --with-cloudflared   # installs 3 LaunchDaemons (app, Caddy, cloudflared)
sudo pmset -a sleep 0 disablesleep 1                 # serve unattended on AC power
```

Daemons run as `chess-server` with `RunAtLoad` + `KeepAlive` (start on boot, restart on crash).
Details + plists: [`deploy/README.md`](deploy/README.md). Verify:

```bash
launchctl print system/io.github.dlbbld.otbchess.app | grep state
curl -s http://localhost:8080/api/health
```

## 11. Reboot survival — VERIFIED (unattended, FileVault disabled)

**Final state:** FileVault was **disabled** (`sudo fdesetup disable`; the SSD stays hardware-encrypted
at rest on Apple Silicon, it just auto-unlocks at boot). An unattended `sudo reboot` was then tested
**without logging in**: the site came up on its own — the tunnel connected within ~10 s of boot and
`https://play.otb-chess.app` was reachable from another device with nobody logged into the iMac.
(Bonus: Jump Desktop remote access also reconnects at boot now, for the same reason.)

> Note: FileVault is whole-disk, so disabling it applies to **all** accounts on this Mac (incl. the
> other user). Account login passwords are unaffected. Re-enable with `sudo fdesetup enable` if you
> later prefer at-boot encryption over unattended reboots.

### History (the FileVault caveat, now resolved)

Before disabling FileVault, a reboot left the daemons **down until the FileVault password was entered
at the console** (the encrypted Data volume — jar, `Caddyfile`, `~/.cloudflared` — was unreadable at
boot), surfacing as Cloudflare **Error 1033** until login. Disabling FileVault removed that gate.

**Why:** this Mac has **FileVault on**, so the APFS **Data volume** (which holds the jar, `Caddyfile`,
and `~/.cloudflared`) stays encrypted at boot until the FileVault password is entered. Until then
**no LaunchDaemon can run**, so `play.otb-chess.app` returns Cloudflare **Error 1033** (tunnel
unresolvable). Observed: boot at 21:28, tunnel down at 21:31, all three daemons started ~21:32 the
instant the disk was unlocked at login — then everything worked with no further action. (Relocating
the files wouldn't help: the whole Data volume is encrypted until unlock.)

So:
- **Planned reboot:** fine — enter the FileVault password once at the console and the server fully
  self-recovers (no other steps).
- **Unattended reboot (power outage, nobody at the keyboard):** the server will stay **down** until
  someone unlocks the disk.

**To make reboots fully unattended**, disable FileVault (security trade-off — the whole disk,
including any personal files on this Mac, is then unencrypted at rest):

```bash
sudo fdesetup disable
```

Decide based on whether unattended uptime or at-rest encryption matters more for this machine.

Verify after any reboot (once unlocked):
```bash
launchctl print system/io.github.dlbbld.otbchess.cloudflared | grep state   # running
curl -s http://localhost:8080/api/health                                    # {"status":"ok",...}
curl -s -o /dev/null -w '%{http_code}\n' https://play.otb-chess.app/        # 200
```

## 12. Deploying updates

Publishing a release does not change what this host serves: it keeps running the built jar until
it is updated here. Run the commands as `chess-server` in `/Users/chess-server/Claude/otb-chess`.

**Operator access.** The default operator is `chess-server`, who owns the checkout and the
LaunchDaemon plists. A different macOS user can instead be granted scoped access — an ACL for
write access to the checkout, plus a `NOPASSWD` sudoers rule limited to the one `launchctl
kickstart` command below — rather than logging in as `chess-server`. Example, for user `NAME`:
```bash
sudo chmod -R +a "NAME allow read,write,execute,delete,delete_child,add_file,add_subdirectory,search,list,file_inherit,directory_inherit" \
  /Users/chess-server/Claude/otb-chess
echo 'NAME ALL=(root) NOPASSWD: /bin/launchctl kickstart -k system/io.github.dlbbld.otbchess.app' \
  | sudo tee /etc/sudoers.d/NAME-otbchess
sudo chmod 440 /etc/sudoers.d/NAME-otbchess
```
**ACL gotcha:** the grant must include `delete_child`. Without it, `write` and `delete` alone are
not enough — Maven's resource-copy step fails with `Operation not permitted` when overwriting a
file it does not own. If that happens anyway, `rm -rf target` first: a clean rebuild recreates
every file under the grantee's own ownership and does not need `delete_child` again.

- **Deploy or roll back.** Both operations require access to GitHub and an authenticated
  GitHub CLI (`gh`). If GitHub is unavailable or authentication fails, stop even for an
  urgent rollback. Resume when the release and tag can be verified again.

  Start with a clean checkout. Set `version` to a published GitHub
  release. Run the whole block together. Stop on any error and investigate without overwriting
  tags. For an annotated tag, the exact `^{}` ref gives the commit. Older lightweight tags
  point directly to commits. Verify both the tag itself and the checked-out commit before
  building. Static HTML, JS and CSS files are served directly from disk with `no-store`.
  Refresh the browser after the checkout changes.

  ```bash
  (
    set -eu
    cd /Users/chess-server/Claude/otb-chess
    version=0.5.1
    ref="refs/tags/$version"
    changes=$(git status --porcelain)
    test -z "$changes"
    published=$(gh api "repos/dlbbld/otb-chess/releases/tags/$version" \
      --jq 'select(.draft == false and .published_at != null) | .tag_name')
    test "$published" = "$version"
    refs=$(git ls-remote --exit-code https://github.com/dlbbld/otb-chess.git "$ref" "$ref^{}")
    tag=$(printf '%s\n' "$refs" | awk -v name="$ref" '$2 == name {print $1}')
    peeled=$(printf '%s\n' "$refs" | awk -v name="$ref^{}" '$2 == name {print $1}')
    test -n "$tag"
    expected=${peeled:-$tag}
    git fetch --no-tags --no-prune origin "$ref:$ref"
    local_tag=$(git rev-parse --verify "$ref")
    local_commit=$(git rev-parse --verify "$ref^{commit}")
    test "$local_tag" = "$tag"
    test "$local_commit" = "$expected"
    git checkout --detach "$expected"
    actual=$(git rev-parse --verify HEAD)
    test "$actual" = "$expected"
    mvn -DskipTests package
    sudo launchctl kickstart -k system/io.github.dlbbld.otbchess.app
  )
  ```
  The daemon is installed system-wide in `/Library/LaunchDaemons` and runs as `chess-server`, so
  the restart asks for an administrator password (unless the operator has the NOPASSWD grant
  above). The build itself does not.
- **Verify**: check the local process first, then the public path — a healthy `localhost:8080`
  does not guarantee Caddy and the Cloudflare Tunnel are serving the new build too:
  ```bash
  curl -s http://localhost:8080/api/version                                # matches the deployed tag
  curl -s http://localhost:8080/api/health                                 # {"status":"ok","websocket":true}
  curl -s -o /dev/null -w '%{http_code}\n' https://play.otb-chess.app/     # 200
  node tools/smoke-ws.mjs wss://play.otb-chess.app                        # OK: gameCreated ...
  ```
  Then play a two-player flow through the public URL.
- **How long the restart takes**: a few seconds from 0.5.1 on, whatever version it replaces. A
  restart into 0.5.0 or an older version (a roll back) can take about a minute when browsers were
  connected shortly before: the new process cannot bind the WebSocket port while the old
  connections expire (`Address already in use` in `app.log`), gives up after 10 seconds, and is
  started again by launchd until it succeeds. The site answers 502 meanwhile. Nothing needs to be
  done; wait and check the version again.
- **Roll back** by running the same block with the previous published version. The game state is
  in memory only, so a restart ends running games — deploy when the site is idle.

## Advice (E-006)

Advice is **off** unless the owner switches it on, and every answer costs money. Everything is set
in the `EnvironmentVariables` of the **installed** app plist
(`/Library/LaunchDaemons/io.github.dlbbld.otbchess.app.plist`); the plist in the repository leaves
advice out. After a change, restart the app (which ends running games).

**1. The key.** Create a key for otb-chess alone in the Claude Console, with a spending limit of
its own - that limit is the hard stop, whatever this application counts. The installed plist can be
read by every user of the machine, so the key does not go into it. Put it into a file that only the
user of the server can read, and name the file in the plist:

```sh
sudo -u chess-server sh -c 'umask 077; mkdir -p ~/.config/otb-chess; cat > ~/.config/otb-chess/anthropic-key'
# paste the key, press Return, then Ctrl-D
```

```xml
<key>ANTHROPIC_API_KEY_FILE</key>
<string>/Users/chess-server/.config/otb-chess/anthropic-key</string>
```

The key is never written into the repository, a log or a chat. (`ANTHROPIC_API_KEY`, the key itself
in the environment, also works, for a machine where the environment is private.) The server warns
at the start if other users can read the key file.

**2. The FIDE texts** for the arbiter are not part of the repository. On the iMac they are in
`/Users/Shared/fide-documents` (see its `README.md`): `pdf/` holds FIDE's documents as downloaded,
`arbiter/` the text files the arbiter answers from, built from the PDFs by
`build-arbiter-texts.py`. The selection is the owner's (the README of the folder lists it): of the
Arbiters' Manual 2026 the introduction, chapters 1 and 2 (the Laws of Chess with the commentary
and the glossary, without the Guidelines), the fair-play regulations and measures of chapter 3
and the section on the conduct of the players of chapter 9; Part III and Article 11 of the Ethics
& Disciplinary Code 2022; the Definitions and Part I of the FIDE Charter 2020. The server reads every `.txt` and `.md` file of the
folder named here when it starts, in the order of the file names:

```xml
<key>OTB_ADVICE_FIDE_DIR</key>
<string>/Users/Shared/fide-documents/arbiter</string>
```

Without it the arbiter answers from the model's own knowledge of the Laws, and the log says so.

**3. The switch and the limits.**

| Variable | Default | Meaning |
|---|---|---|
| `OTB_ADVICE` | off | `on` offers advice. |
| `OTB_ADVICE_DAILY_LIMIT_USD` | none | What the advisers may cost in a day. Without it the day's sum is only counted and logged; with it, at the limit advice closes until the next day. The hard stop is the spending limit of the key at Anthropic. |
| `OTB_ADVICE_SPEND_FILE` | `logs/advice-spend.txt` | Where the sum of the day is kept (a date and an amount). The server must be able to replace this file atomically. With a daily limit, while calls are outstanding the stored amount reserves the limit, so a crash keeps advice closed for the day. On the iMac: `/Users/chess-server/Library/Logs/otb-chess/advice-spend.txt`. |
| `OTB_ADVICE_MAX_QUESTIONS` | `50` | Questions one browser tab may ask in all. |
| `OTB_ADVICE_MODEL` | `claude-opus-5-5` | The model. |
| `OTB_ADVICE_EFFORT` | `low` | `low`, `medium` or `high`: how much the model reasons. More is slower and dearer, and a player's clock runs while they wait. |
| `OTB_ADVICE_KEEP_READY` | `5m` | `5m` or `1h`: how long the API keeps the advisers' documents ready between questions (see the cost below). |
| `OTB_ADVICE_TIMEOUT_MS` | `60000` | Total time a visitor waits for an answer, including time in the queue and provider retries. |
| `OTB_ADVICE_PRICE_INPUT`, `_OUTPUT`, `_CACHE_READ`, `_CACHE_WRITE` | by model | US dollars per million tokens, for a model whose prices the application does not know (it knows `claude-opus-5-5`, `claude-sonnet-5-5`, `claude-fable-5-2` and `claude-haiku-5-5`, whose prices are higher for a prompt over 100,000 tokens). Each one set here holds for every length of prompt; one not set, or not a valid number, keeps the known price, including Haiku's higher prices for a long prompt. |
| `OTB_ADVICE_MAX_QUESTION_CHARS` | `1000` | The longest question. |
| `OTB_ADVICE_IDLE_MS` | `1800000` | After how long without use a chat is deleted. |
| `OTB_ADVICE_PURGE_MS` | `60000` | How often chats without use are looked for; the tests shorten it. |

At the start the log (`app.log`) names the model, the limit, what was spent today and the size of
the documents - never the key:

```text
[advice] connected: model claude-opus-5-5, effort low, documents kept ready for five minutes, no daily limit (spent today $0.00); app advice knows 4 documents (169,775 characters), the arbiter 12 (446,488 characters, 10 of them FIDE texts)
```

**What a question costs.** Nearly all of it is the documents that go along with every question:
about 60,000 tokens for app advice and about 150,000 for the arbiter with the FIDE texts of the
iMac. Measured on 2026-12-01 with `claude-opus-5-5`, effort `low`, on 48 questions:

| | App advice | Arbiter |
|---|---|---|
| First question, or the first after the documents were dropped | $0.30 | $0.76 |
| A further question while the documents are kept ready | $0.02 | $0.03 to $0.05 |
| Time to the answer | 1 to 4 seconds | 1 to 8 seconds |

With `OTB_ADVICE_KEEP_READY=1h` a first question costs 1.6 times as much (about $0.48 and $1.20, not
measured) and every question in the following hour the low price. That pays as soon as an adviser
is asked a second time in an hour, but not within five minutes. Fewer or shorter texts, or a
cheaper model, lower the cost. The test set of 2026-12-21 showed that `claude-sonnet-5-5` and
`claude-haiku-5-5` do not answer well enough: they add rules that were not asked, apply rules to the
position or get them wrong (`docs/e-006-advice-test-cases.md`).

**Data protection.** With the advisers connected, a question, the conversation before it and - for
the arbiter - the record of the game are sent to Anthropic. No address or other data of the
visitor is sent. Anthropic's statements on how long it keeps API data and that it does not train on
it by default: <https://privacy.claude.com/en/articles/7996866-how-long-do-you-store-my-organization-s-data>,
<https://platform.claude.com/docs/en/manage-claude/api-and-data-retention>. The note under the
text box tells the visitor.

### Advice on Windows (the ThinkPad, for testing)

The same key as the iMac's can be used; the spending limit of the key in the Console covers both
machines. A copy of `arbiter/` is in the owner's Google Drive, folder `otb-chess\arbiter`; the
server reads a local copy, so that it does not depend on Drive having the files on the disk.

1. The FIDE texts, copied from Drive (again after a change of the selection):

   ```bat
   robocopy "G:\My Drive\...\otb-chess\arbiter" "C:\fide-documents\arbiter" /MIR
   ```

2. The key, in a file of its own (PowerShell; paste the key when asked):

   ```powershell
   New-Item -ItemType Directory -Force "$env:USERPROFILE\.config\otb-chess" | Out-Null
   Read-Host "Paste the key" | Set-Content -NoNewline -Encoding ascii "$env:USERPROFILE\.config\otb-chess\anthropic-key"
   ```

   Not `ANTHROPIC_API_KEY` as a variable of the user: Claude Code reads that variable too and would
   then use the key, and its credit, for itself.

3. The settings, once; they apply to terminals opened afterwards:

   ```bat
   setx OTB_ADVICE on
   setx ANTHROPIC_API_KEY_FILE "%USERPROFILE%\.config\otb-chess\anthropic-key"
   setx OTB_ADVICE_FIDE_DIR "C:\fide-documents\arbiter"
   setx OTB_ADVICE_DAILY_LIMIT_USD 20
   ```

   The browser tests switch advice off and drop these settings for their own servers: they never
   reach the model.

4. `start.bat advice`, then <http://localhost:8080>. The log names the model and the documents
   (`[advice] connected: ...`); "cannot be read" means step 2 went wrong.

The paid test set (`tests/e2e/advice-trial.spec.ts`) runs with the same settings after
`npm run build:server`: `set OTB_ADVICE_TRIAL=real`, then
`npx playwright test tests/e2e/advice-trial.spec.ts`. Every run costs money.

## Reference

- Logs: `~/Library/Logs/otb-chess/{app,caddy,cloudflared,usage}.log`
- Tunnel config + creds: `~/.cloudflared/config.yml`, `~/.cloudflared/<TUNNEL_ID>.json`, `cert.pem`
- App env: `OTB_BIND_HOST`, `OTB_HTTP_PORT`, `OTB_WS_PORT`, `OTB_CADDY_LISTEN`, `OTB_MAX_GAMES`,
  `OTB_ROOM_TTL_MS`, `OTB_ENDED_ROOM_TTL_MS`, `OTB_MAX_MSG_CHARS`, `OTB_MAX_VIOLATIONS`, `OTB_WS_ALLOWED_ORIGINS`,
  `OTB_USAGE_LOG`, `OTB_USAGE_RETENTION_DAYS`, `OTB_DISCONNECT_GRACE_MS`, and for advice the
  variables of the next section. (`OTB_ADVICE_TEST_VERDICTS` is for the automated tests of the
  penalties only and is never set on the site.)
- Finished rooms are retained for at least 30 minutes after the result
  (`OTB_ENDED_ROOM_TTL_MS`, milliseconds). After that, a room is reclaimed only when
  both players are disconnected. Cleanup runs periodically and before new game creation;
  active games and connected players' rematches are retained.
