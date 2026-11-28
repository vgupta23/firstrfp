# FirstRFP: where buyers and suppliers meet

FirstRFP (the RFI Portal) lets buyers (SME and Legal staff) issue Requests for Information and lets vetted suppliers
(vendors) respond. Spring Boot backend (`backend/`), React frontend (`frontend/`), Keycloak, Postgres.

![Vendor dashboard](docs/ui-preview/app-vendor-dashboard-light.png)

## Features

- RFI lifecycle with Legal approval: DRAFT, LEGAL_REVIEW, APPROVED, PUBLISHED, CLOSED; unique numbers (`RFI-2026-0001`);
  what Legal approves is frozen and is exactly what vendors see.
- SurveyJS questionnaire builder plus a reusable question bank.
- Vendor self-registration, document-based vetting (NDA, credit check), qualification with expiry and renewal.
- Vendor responses with drafts, submit, withdraw, file attachments; CSV and Excel export for staff.
- Deadlines with automatic closing and reminders, addenda (Legal-approved) and a clarification Q&A.
- Keycloak login with MFA for internal roles, append-only audit log, ClamAV scanning of every upload, retention rules.

![RFI list (SME)](docs/ui-preview/app-sme-rfis-light.png)
![Vendor vetting queue (Legal)](docs/ui-preview/app-legal-vetting-light.png)

## Contents

- [Quick start](#quick-start)
- [Install and run from scratch (step-by-step for beginners)](#install-and-run-from-scratch-step-by-step-for-beginners)
- [Third-party software and licensing](#third-party-software-and-licensing)
- [Architecture](#architecture)
- [Documentation](#documentation) (the full index is [docs/README.md](docs/README.md))
- [Local environment](#local-environment) and [Keycloak theme](#keycloak-theme)
- [Deploy to Docker Desktop](#deploy-to-docker-desktop)
- [Virus scanning (ClamAV)](#virus-scanning-clamav)
- [Backend](#backend), [Frontend](#frontend), [End-to-end tests](#end-to-end-tests)
- [Security & operations](#security--operations)
- [License](#license)

## Quick start

Needs Docker, Git, `openssl` and `python3`; new to all of this? Follow the [step-by-step playbook](#install-and-run-from-scratch-step-by-step-for-beginners).

    scripts/gen-env.sh                                         # 1. generate .env and your private logins (DEFAULTS.md)
    docker compose -p rfi-portal --profile app up --build -d   # 2. build and start everything (first start takes minutes)
    open http://localhost:5173                                 # 3. open the app (logins are in your local DEFAULTS.md)

## Install and run from scratch (step-by-step for beginners)

This chapter takes you from "I just found this repository" to a working copy of FirstRFP on your own computer. You only
need to copy and paste commands. You do **not** need to know Java, Node or Docker. Everything runs inside Docker
containers, and nothing is installed on your computer except Docker itself and the small tools listed below.

### What you will get

You will get a complete, private copy of the portal that runs only on your own computer: a web application where buyers
(SME and Legal staff) publish Requests for Information and vetted vendors answer them, with login, a fake mailbox that
catches all emails, and a virus scanner for uploads. It is meant for trying the product, demos and development. It is
**not** a production deployment (see "Not production-ready" in [Deploy to Docker Desktop](#deploy-to-docker-desktop)).

| What | Address | You use it for |
| --- | --- | --- |
| The portal | http://localhost:5173 | everything: this is the only address you normally type |
| Keycloak (login system) | http://localhost:8180 | you are sent there automatically to sign in; its admin console is optional |
| Mailpit (fake mailbox) | http://localhost:8025 | reading the emails the portal "sends" (set-password links) |
| Mailpit SMTP | port 1025 | internal, the portal delivers email here |
| PostgreSQL (database) | port 5432 | internal; you never need to open it |
| ClamAV (virus scanner) | port 3310 | internal |

All of these listen on your own machine only (`127.0.0.1`); nobody else on your network can reach them.

**Time and resources (approximate; measured on a 4-CPU, 10 GB Docker Desktop VM on an Apple Silicon Mac):**

| Item | Expect |
| --- | --- |
| Download and build, first time | several minutes to a quarter of an hour, depending on your internet speed. Docker downloads about 2.6 GB of images the stack runs on (Postgres 692 MB, Keycloak 731 MB, ClamAV 391 MB, Mailpit 51 MB, plus the two images built here: backend 633 MB and frontend 82 MB, sizes as shown by `docker image ls`), plus build-only images (Maven, about 850 MB, and Node) and the Maven and npm packages. |
| ClamAV first start | the virus-signature database is downloaded on the first start. The compose file allows up to 6 minutes (`start_period: 6m`) and the backend waits for it, so the very first start is the slow one. Later starts reuse the downloaded database (about 175 MB on disk) and are quick. |
| Memory (RAM) | the running stack used about 3.3 GiB in total on the test machine (Keycloak about 1.6, ClamAV about 1.0, backend about 0.6; ClamAV is capped at 3 GiB by `mem_limit: 3g`). Give Docker **at least 6 GB**, 8 GB if you also build while other things run. |
| CPU | 2 cores work; 4 are comfortable. Keycloak and the builds use the most CPU. |
| Disk | about 10 GB free: images, the build cache (several GB on the test machine) and the data volumes (about 220 MB). |
| Apple Silicon note | the ClamAV image `clamav/clamav:1.4.7` is published for `linux/amd64` only (checked with `docker buildx imagetools inspect`), so on an Apple Silicon Mac it runs under emulation. Docker prints a platform warning; this is expected, and it is one reason the first ClamAV start is slow. The same applies to any ARM machine (for example a Linux or Windows ARM computer): the image is amd64-only, so Docker must be able to emulate it, which Docker Desktop does by default. |

### Requirements checklist

| You need | Details |
| --- | --- |
| Operating system | **macOS** (Apple Silicon or Intel; the project was developed and tested on Apple Silicon), **Windows 10/11 with WSL 2** (use the Ubuntu terminal of WSL for every command below; `scripts/gen-env.sh` is a bash script, so plain PowerShell or CMD will not work; Git Bash can work if `python3` and `openssl` are installed there, but WSL is the recommended way and it is not tested here), or **Linux** (any recent distribution with Docker). |
| Docker | **Docker Desktop** (macOS, Windows) or **Docker Engine plus the Compose v2 plugin** (Linux). The compose file uses `profiles`, `depends_on` with `condition: service_healthy`, the top-level `name:` and `${VAR:?message}`, which need Compose v2 (the `docker compose` command with a space; the old `docker-compose` 1.x is not supported), and the Dockerfiles use BuildKit cache mounts (default since Docker Engine 23.0). The stated minimum is therefore Docker 23.0 or newer with Compose 2.20 or newer; this is a conservative floor and only the versions below were actually tested: Docker Engine 29.9.3 with Compose v5.7.0. |
| Git | to download the code (any recent version). Alternatively download the ZIP from GitHub, but then updates are manual. |
| `openssl` | used by `scripts/gen-env.sh` to create random keys. Pre-installed on macOS and most Linux systems. |
| `python3` | 3.8 or newer, standard library only; used by `scripts/gen-env.sh`. macOS: part of the Xcode command line tools (`xcode-select --install`) or install from python.org; Ubuntu/WSL: `sudo apt install python3`. |
| A web browser | any current Chrome, Edge, Firefox or Safari. |
| An authenticator app | Google Authenticator, Microsoft Authenticator, Authy, 1Password or similar, on your phone or computer. Staff accounts need a six-digit code at every sign-in. |
| Free ports | 5173, 8180, 8025, 1025, 5432 and 3310 (nothing else may already use them; see Troubleshooting). |
| Internet access | to download images, Maven and npm packages while building, and the ClamAV virus signatures on first start. |
| Java and Node | **not needed** for this Docker route. They are only needed to develop the code: JDK 21 (the Maven wrapper is included in the repository) and Node 22 (the Dockerfile builds with Node 22.12) with npm. See [docs/development.md](docs/development.md). |

### Step-by-step playbook

**Step 1. Install Docker and check it works.**

- macOS or Windows: install Docker Desktop from https://www.docker.com/products/docker-desktop/ and start it (wait until the whale icon says it is running). On Windows, tick "Use WSL 2" during setup and enable your Ubuntu distribution under Settings, Resources, WSL integration.
- Linux: follow https://docs.docker.com/engine/install/ and install the "Docker Compose plugin" too.

Open a terminal (macOS: the Terminal app; Windows: the Ubuntu app, which is WSL; Linux: your terminal) and run:

```bash
docker version
docker compose version
```

You should see a "Client" and a "Server" section with version numbers, and a line like `Docker Compose version v2...` (or newer).

If it doesn't work:
- `Cannot connect to the Docker daemon` or `error during connect`: Docker is not running. Start Docker Desktop and wait until it says it is running, then try again. On Linux: `sudo systemctl start docker`, and add yourself to the `docker` group or prefix commands with `sudo`.
- `docker: 'compose' is not a docker command`: your Docker is too old or lacks the Compose plugin. Update Docker Desktop, or install the `docker-compose-plugin` package on Linux.
- Docker Desktop: Settings, Resources, set memory to at least 6 GB.

**Step 2. Install Git.**

```bash
git --version
```

If a version prints, you are done. Otherwise: macOS: running `git` offers to install the developer tools; Windows/WSL and Ubuntu: `sudo apt update && sudo apt install git`; other Linux: use your package manager. Also check the other tools:

```bash
openssl version
python3 --version
```

If either says "command not found": install it as described in the requirements table (Ubuntu/WSL: `sudo apt install openssl python3`).

**Step 3. Get the code.**

```bash
git clone https://github.com/vgupta23/firstrfp.git
cd firstrfp
```

You should see the clone progress and then be inside a folder called `firstrfp`. Every command below is run from this folder. On Windows, run this inside the WSL Linux filesystem (for example in your home folder `~`), not under `/mnt/c/...`: it is much faster and avoids permission and line-ending trouble.

If it doesn't work: `git: command not found` means step 2 was skipped; a network error means no internet or a proxy blocks GitHub.

**Step 4. Generate your private secrets.**

```bash
scripts/gen-env.sh
```

(If you get `Permission denied`, run `bash scripts/gen-env.sh` instead.) The script creates random passwords and keys that only your installation uses. Nothing secret is stored in the repository. It prints a few lines such as `gen-env: .env updated: ...` (names of what was added, never values) and, if no QR tool is installed, a harmless `hint: no QR tool found`. It creates these files, all private and all ignored by Git:

| File or folder | What it holds |
| --- | --- |
| `.env` | the database password, the key that encrypts tax IDs, the Keycloak admin password, the backend's client secret, the password and authenticator secret of the four seeded accounts, and the (empty) SurveyJS license key |
| `keycloak/generated/rfi-realm.json` | the login system's configuration with the secrets and the seeded accounts filled in |
| `DEFAULTS.md` | **your** list of logins: URLs, usernames, passwords, authenticator setup and the Keycloak admin login |
| `local-defaults/` | `totp-<user>.txt` with the authenticator setup link (and PNG QR codes if `qrencode` is installed) |
| `frontend/e2e/.env.local` | what the automatic browser tests read; you can ignore it |

These files are **private**. Never share them, post them, attach them to an issue or commit them. Git ignores them on purpose. Running the script again is safe: it only adds what is missing and never changes an existing value.

If it doesn't work: `missing prerequisite: python3` (or `openssl`): install it (step 2). On Windows `bad interpreter`, `$'\r': command not found` or similar: the file has Windows line endings. Run `git config core.autocrlf input`, delete the `firstrfp` folder, clone again (inside WSL), or run `sed -i 's/\r$//' scripts/gen-env.sh`.

**Step 5. Build and start everything.**

```bash
docker compose -p rfi-portal --profile app up --build -d
```

This builds the backend and the web app from the source in the repository, downloads the other images, and starts all six services in the background (`-d`). The first run takes the time described above. `--profile app` means "also start the portal itself, not just the supporting services".

Watch the progress:

```bash
docker compose -p rfi-portal --profile app ps
docker compose -p rfi-portal --profile app logs -f backend
```

(Press `Ctrl+C` to stop watching the log; the services keep running.) You are ready when the STATUS column of `ps` shows `healthy` for all six services (a seventh entry, `keycloak-db-init`, is a one-time setup step that creates Keycloak's database and then shows `Exited (0)`; that is success, not a failure): `postgres`, `mailpit`, `keycloak`, `clamav`, `backend` and `frontend`. The order is automatic: the backend waits for Postgres, Keycloak and ClamAV to be healthy, and the frontend waits for the backend. So on the first run `backend` and `frontend` may be missing or `starting` for several minutes while ClamAV downloads its signatures (`clamav` shows `starting`). That is normal. The backend log ends with a line saying it started (`Started ... in ... seconds`).

If it doesn't work:
- `required variable POSTGRES_PASSWORD is missing a value: run scripts/gen-env.sh`: step 4 was not done in this folder. Run it, then repeat step 5.
- `port is already allocated` or `address already in use`: see the Troubleshooting table.
- The build fails with a download or network error: check your internet connection and repeat the command; it continues where it stopped.
- `clamav` stays `starting` for more than 10 minutes: see Troubleshooting.

**Step 6. Open the app.**

Open **http://localhost:5173** in your browser (use exactly `localhost`, not `127.0.0.1`: the login only allows that address). You see the FirstRFP start page with a short "how it works", a **Sign in** button and a **Register your company as a supplier** link. **Sign in** takes you to the FirstRFP sign-in page served by Keycloak (address `localhost:8180`) with username and password fields. Vendors register through the start page link (or the sign-in page's "New supplier? Register your company" link), see step 8.

![Start page](docs/ui-preview/landing-light.png)

If it doesn't work: a blank page or a login loop: see Troubleshooting. "This site can't be reached": the `frontend` service is not healthy yet, wait and check `ps`.

**Step 7. Find your logins and set up the authenticator.**

Open the file `DEFAULTS.md` in the project folder with any text editor (`cat DEFAULTS.md` in the terminal). It is created for your install only and contains, with the real values for your copy:
- the table of addresses (the same as above),
- the four seeded portal accounts `sme`, `legal`, `vendor` and `admin`, their emails, roles and **one shared password**, and which of them need an authenticator code (`sme`, `legal`, `admin` do, `vendor` does not),
- the base32 authenticator secret shared by those three accounts and how to use it,
- the Keycloak admin console login (a separate account from the portal `admin`) and the service-account secret.

Set up the authenticator app once (all three staff accounts share the same secret, so one entry works for all of them):
1. If PNG QR codes were created (`local-defaults/totp-admin.png`), open the image and scan it with the app. They are only created when a QR tool is available: install `qrencode` (e.g. `brew install qrencode`) or the Python module (`python3 -m venv ~/qrvenv && ~/qrvenv/bin/pip install "qrcode[pil]"`, then run `~/qrvenv/bin/python` as the interpreter for the script: `~/qrvenv/bin/python -c "import qrcode,sys;qrcode.make(open('local-defaults/totp-admin.txt').read().strip()).save('local-defaults/totp-admin.png')"`). With `qrencode`, simply run `scripts/gen-env.sh` again.
2. Otherwise use manual entry, which works in every app: choose "Enter a setup key" (or "Add manually"), type any account name such as `FirstRFP`, paste the **base32 secret from `DEFAULTS.md`**, and choose a **time-based** key. The app then shows a six-digit code that changes every 30 seconds.
3. The same secret is also inside the link in `local-defaults/totp-admin.txt` (the part after `secret=`), for apps that accept an `otpauth://` link.

If it doesn't work: "invalid code" at sign-in: see Troubleshooting.

**Step 8. Guided first-run tour (about 10 to 15 minutes).**

You will play every role. Use one normal browser window and one private/incognito window, or log out between roles (top-right **Log out**). Staff sign-in always asks for password and then the six-digit code; the code of a given 30-second window cannot be used twice, so if a code is rejected after a recent login, wait for the next code.

*Part A: the administrator creates two staff users*

1. Go to http://localhost:5173 and sign in as `admin` with the password and authenticator code. You land on the **Admin** page (left menu: RFIs, Vendors, Question bank, Admin).
2. Under **Create internal user** fill **Email** (for example `sme1@example.com`), **First name**, **Last name**, choose **Role** `sme_role`, and click **Create user**. The page confirms "User created. A set-password email was sent to ...".
3. Repeat with another email (for example `legal1@example.com`) and role `legal_role`.
4. Open Mailpit at http://localhost:8025. Mailpit is a fake mailbox that runs on your computer: the portal and Keycloak are configured to send **all** email to it instead of the internet, so no real email is ever sent and you can read every message in the browser. Open the message for `sme1@example.com` and click the link in it. Keycloak shows a "Click here to proceed" style page; continue, set a new password (at least 12 characters), and when asked to configure a mobile authenticator scan the QR code or choose the "unable to scan" link to see the key, add it to your authenticator app as a new entry, and type the code it shows. Do the same for the `legal1@example.com` message. You now have your own SME and Legal users; each has its own authenticator entry.

*Part B: a vendor registers and uploads documents*

5. In a private window open http://localhost:5173 and click **Register your company as a supplier** (the sign-in page also has a "New supplier? Register your company" link below the form). Fill the required fields (marked *): **Legal business name**, **Entity type**, **Tax ID (EIN/TIN)** (any made-up number for a test), the **Registered address** fields (line 1, city, state / region, postal code, country), at least one owner (**Owner 1 name**, **Owner 1 title**, **Owner 1 ownership %**, 100 is fine), the contact fields (**First name**, **Last name**, **Job title**, **Phone**) and **Email (your login)**, for example `vendor1@example.com`. Click **Register**. The page says "Check your email to verify your address and set your password."
6. In Mailpit open the message to `vendor1@example.com`, follow the link and set a password. Sign in at http://localhost:5173 (no authenticator is needed for vendors). The vendor **Dashboard** says "Complete your profile and upload your NDA and credit-check documents". The menu item **Active RFIs** is greyed out until the vendor is qualified.
7. Open **Vetting & Profile**. Under **Documents** choose **Document type** `NDA`, choose a small PDF, PNG or JPG file (up to 10 MB; any small test PDF; a file renamed to .pdf is rejected because the real file type is checked) and click **Upload**. The upload takes a moment because ClamAV scans it. Then choose `Credit check`, pick another file and click **Upload**. Both lines under Documents now show "✓ uploaded" and the dashboard says "Under review by Legal".

*Part C: Legal qualifies the vendor*

8. As the Legal user (`legal1@example.com`, or the seeded `legal`) open **Vendors**. The default filter **Status** is "Documents submitted". Click **Review** next to the vendor, use **Download** to look at the documents, optionally write a **Decision note**, and click **Qualify** (leave "Qualified until" empty for the default of 12 months). The status badge changes to QUALIFIED and the vendor receives an email in Mailpit. (Shortcut: **Pre-vet** qualifies without documents.)

*Part D: SME builds and submits an RFI*

9. As the SME user (`sme1@example.com`, or the seeded `sme`) open **Question bank** and click **Add question**. Leave **Edit category** as, say, `General`, and replace the **Question JSON** with `{"type":"text","name":"company_size","title":"How many people work in your company?"}`, then click **Save**.
10. Open **RFIs**, click **New RFI**, enter a **Title** and **Description**, set **Close date (your local time)** to a time in the future (for example tomorrow), and click **Create**. You land on the RFI page with status DRAFT and a number such as `RFI-2026-0001`.
11. In the **Question bank** panel on that page tick your question (use **Search** to find it) and click **Add selected**. You can also design more questions in the form designer above it (SurveyJS Creator; it shows a trial banner, see [Third-party software and licensing](#third-party-software-and-licensing)). Click **Save** (the button is enabled when there are unsaved changes).
12. Check the **Response deadline** is in the future (use **Set deadline** if you changed it), then click **Submit for Legal review**. The status becomes LEGAL_REVIEW.

*Part E: Legal approves, SME publishes*

13. As Legal open **RFIs**, click the RFI title and review it. Click **Approve** (or write a **Return comment** and click **Return to SME** to send it back; the SME sees a "Returned by Legal" banner). The status becomes APPROVED.
14. As the SME open the RFI and click **Publish** (it is only enabled when the deadline is in the future). The status becomes PUBLISHED and qualified vendors are emailed (see Mailpit).

*Part F: the vendor responds*

15. As the vendor open **Active RFIs** (now clickable) and click the RFI title. Answer the question, click **Save draft** to keep it, then **Submit response** and confirm the dialog. A "Response received" email arrives in Mailpit. (Until the deadline the vendor can use **Withdraw** and submit again.)

*Part G: staff read and export the responses*

16. As SME or Legal open **RFIs**, click **Responses** on the row (or **View responses** on the RFI page). Click the **View** button of a response to read the answers, and use **Export CSV** or **Export Excel** to download them.

Finished. For the rest of the lifecycle (closing, addenda, clarification questions) see [docs/roles-and-permissions.md](docs/roles-and-permissions.md) and [docs/domain-model.md](docs/domain-model.md).

**Step 9. Day-to-day use.**

All commands run in the `firstrfp` folder.

| Task | Command | Notes |
| --- | --- | --- |
| Stop (keeps everything) | `docker compose -p rfi-portal --profile app stop` | containers and all data stay as they are |
| Start again | `docker compose -p rfi-portal --profile app start` | fast; ClamAV reuses its signature database; wait for `healthy` in `ps` |
| See what runs | `docker compose -p rfi-portal --profile app ps` | |
| Read logs | `docker compose -p rfi-portal --profile app logs -f backend` | replace `backend` with `keycloak`, `clamav`, `frontend`... |
| Update to a newer version | `git pull` then `docker compose -p rfi-portal --profile app up --build -d` | rebuilds changed images and recreates changed containers; if `.env` or the realm template changed, also run `scripts/gen-env.sh` first; a changed realm template or rotated secret is applied only by `scripts/reset-keycloak.sh` (see below) |
| Remove containers, keep data volumes | `docker compose -p rfi-portal --profile app down` | Keeps all data, including Keycloak's users: Keycloak stores them in its own database (`keycloak`) inside the Postgres volume, so after `down` and `up` every account you created still exists. |
| Back up | `docker compose -p rfi-portal exec -T postgres pg_dump -U rfi -Fc rfi > rfi.dump` and `docker compose -p rfi-portal exec -T postgres pg_dump -U rfi -Fc keycloak > keycloak.dump` | Both databases (portal data and Keycloak users) are needed for a complete backup; uploaded files are in the `uploads` volume. Keep the dumps and your `.env` private. Restore with `pg_restore` into an empty database of the same name. |
| Re-import the Keycloak realm | `scripts/reset-keycloak.sh` | Needed only after changing `keycloak/rfi-realm.template.json` or running `scripts/gen-env.sh --rotate`: Keycloak imports the realm file once and then keeps its own data. **Deletes every Keycloak user created since the first start** (asks first; `--yes` skips the question). |

**Upgrading an existing install to the version that stores Keycloak data in Postgres:** run `scripts/gen-env.sh` first (it adds `KEYCLOAK_DB_PASSWORD` to your `.env`), then `docker compose -p rfi-portal --profile app up -d`. The first start creates Keycloak's database empty and imports the realm, so users that existed only in the old embedded Keycloak database (admin-created staff, registered vendors) are gone; their rows in the portal database remain. Create them again on the admin page or through registration. The seeded accounts and their passwords are unchanged. From then on Keycloak data persists.

**Reset to a blank install** (deletes ALL data: portal database, Keycloak users and settings (they live in the same Postgres volume), uploaded files, ClamAV signatures; accounts created in the tour disappear):

```bash
docker compose -p rfi-portal --profile app down -v
```

Then start again with step 5. Your `.env` secrets are reused, which is fine because the database is new. If you also want brand-new secrets, delete the generated files first and generate them again:

```bash
rm -f .env DEFAULTS.md frontend/e2e/.env.local
rm -rf keycloak/generated local-defaults
scripts/gen-env.sh
```

Do not delete `.env` while the old data volumes still exist: the database password and the encryption key for stored tax IDs are baked into the data, which is why `scripts/gen-env.sh --rotate` changes the Keycloak admin password, the backend client secret and the seeded accounts' password and authenticator secret but deliberately **never** the database password or the encryption key. Keycloak imports the realm only once and keeps its data in the database, so after `--rotate` run `scripts/reset-keycloak.sh` (this deletes users created in Keycloak since the first start) and recreate the backend (`docker compose -p rfi-portal --profile app up -d --force-recreate backend`) so both use the new secrets.

**Uninstall completely:**

```bash
docker compose -p rfi-portal --profile app down -v --rmi all
cd ..
rm -rf firstrfp
```

`--rmi all` also removes the downloaded images of this project; `rm -rf` deletes the folder including your private files. Docker Desktop itself is uninstalled like any other application.

**Step 10. Troubleshooting.**

| Symptom | Cause and fix |
| --- | --- |
| `Cannot connect to the Docker daemon` / `error during connect` | Docker is not running. Start Docker Desktop (or `sudo systemctl start docker` on Linux) and retry. |
| `Bind for 0.0.0.0:5173 failed: port is already allocated` (or 8180, 8025, 1025, 5432, 3310) | Another program or container uses that port. Find it: macOS/Linux `lsof -i :5173`; Windows (PowerShell) `netstat -ano \| findstr :5173`; any OS `docker ps` shows containers publishing the port. Stop that program (a local Postgres on 5432 is the usual culprit) or another copy of this stack, then run the `up` command again. |
| `required variable POSTGRES_PASSWORD is missing a value: run scripts/gen-env.sh to create .env` (or `KEYCLOAK_DB_PASSWORD`, `KEYCLOAK_ADMIN_PASSWORD`, `KEYCLOAK_ADMIN_CLIENT_SECRET`, `RFI_CRYPTO_KEY`) | The compose file refuses to start without the generated `.env`. Run `scripts/gen-env.sh` from the project folder, then repeat the command. |
| `missing prerequisite: python3` / `openssl` | Install it (step 2) and run the script again. |
| `scripts/gen-env.sh: Permission denied`, `bad interpreter`, `\r: command not found` (Windows) | Run it with `bash scripts/gen-env.sh`. For Windows line endings, clone again inside WSL (the repository's `.gitattributes` keeps `*.sh` as LF) or run `sed -i 's/\r$//' scripts/gen-env.sh`. Use WSL, not PowerShell. |
| `clamav` stays `starting` or becomes `unhealthy`; `backend` never starts; uploads fail with 503 | The first start downloads the virus signatures and can take several minutes (the check allows 6 minutes, then retries). Look at `docker compose -p rfi-portal logs clamav`: messages about downloading `main.cvd`/`daily.cvd` are normal. If it fails to download, check your internet or firewall; if it is killed, give Docker more memory (ClamAV is capped at 3 GB). Uploads return 503 until it is healthy (the backend refuses to accept unscanned files). |
| `keycloak` unhealthy or the sign-in page does not load | Keycloak needs about a minute to boot (its health check waits 40 s first). Check `docker compose -p rfi-portal logs keycloak`. If you changed `.env` after the first start, recreate it: `docker compose -p rfi-portal --profile app up -d --force-recreate keycloak backend` (a changed realm secret additionally needs `scripts/reset-keycloak.sh`). A missing `keycloak/generated/rfi-realm.json` means `scripts/gen-env.sh` has not been run. |
| A blank page, "Redirecting to sign in..." on a page other than the start page (protected pages sign you in automatically), or a login loop | Use exactly http://localhost:5173 (not `127.0.0.1` or another host name; the realm only allows that origin). Make sure Keycloak at http://localhost:8180 opens and that all services are `healthy`. Clear the site's cookies or try a private window. |
| "Invalid authenticator code" | The code depends on the clock. Make sure your phone and computer have automatic date and time switched on. Wait for a fresh code (a code can be used only once and expires after 30 s). Check that you added the base32 secret as a **time-based** key with 6 digits. After `scripts/gen-env.sh --rotate` the old authenticator entry no longer works; add the new secret. |
| Password does not work | The seeded accounts use the shared password from `DEFAULTS.md` (not your own). If you rotated or regenerated secrets after the first start, run `scripts/reset-keycloak.sh` so Keycloak re-imports the realm (it keeps its data and imports the realm file only once). Brute-force protection locks an account for a short time after 5 failures. |
| Password-reset or registration email is missing | Open http://localhost:8025 (Mailpit). It is the only mailbox. Registration emails are sent in the background, so wait a few seconds and check `docker compose -p rfi-portal logs backend`. |
| Database error after regenerating `.env` | The database volume keeps the old password. Restore the old `.env` or reset with `down -v`. |

**Step 11. Where to go next.**

- [docs/README.md](docs/README.md): the documentation index.
- [docs/architecture.md](docs/architecture.md): how the pieces fit together, with diagrams.
- [docs/roles-and-permissions.md](docs/roles-and-permissions.md): who may do what.
- [docs/domain-model.md](docs/domain-model.md): RFI, vendor and response lifecycles.
- [docs/configuration.md](docs/configuration.md): every setting and environment variable (including real email).
- [docs/api-reference.md](docs/api-reference.md): the REST API.
- [docs/events-jobs-and-emails.md](docs/events-jobs-and-emails.md): which emails are sent and when.
- [docs/development.md](docs/development.md): developing and testing the code.

### Developer route (optional)

To change the code rather than just run it you need **JDK 21** (the repository contains the Maven wrapper `backend/mvnw`, Maven 3.10.x is downloaded automatically), **Node 22** with npm (the Docker build uses Node 22.12) and Docker (for the infrastructure and for the Testcontainers-based tests). Running the tests, the dev servers and the conventions are in [docs/development.md](docs/development.md); the short versions are in the [Backend](#backend), [Frontend](#frontend) and [End-to-end tests](#end-to-end-tests) sections below.

## Third-party software and licensing

FirstRFP's own code is MIT licensed (see [License](#license)), but it runs on and bundles other people's software, each
under its own terms. This section is a **practical summary, not legal advice**. Licenses and vendor terms can change, so
check the upstream sources before you rely on anything here, especially for commercial or redistributed use.

Where a license was checked on this repository's pinned versions, the check is named in the last column of the first
table; where it could not be checked locally, the table says "verify at" with the upstream address instead of asserting.

| Component | How this project uses it | License | What it means for you |
| --- | --- | --- | --- |
| **SurveyJS `survey-core`, `survey-react-ui`** 3.2.7 | The form engine vendors use to fill in responses (`frontend/src/components/SurveyRespond.tsx`). Shipped inside the frontend bundle. | MIT (`npm view survey-core license` and `node_modules/*/package.json`) | Free for any use, including commercial. Keep the copyright notice. |
| **SurveyJS Survey Creator `survey-creator-core`, `survey-creator-react`** 3.2.7 | The form designer SMEs and Legal use to build RFI questionnaires (`frontend/src/components/SurveyCreatorPanel.tsx`). Shipped inside the frontend bundle. | **Commercial** (`package.json` says `SEE LICENSE IN LICENSE`; the LICENSE file is Devsoft Baltic OÜ's end-user agreement, licensing "on a per-developer basis" for business and government use) | **Needs a paid SurveyJS developer license for commercial use** (see the notes below). Without a key it runs in trial mode. SurveyJS publishes the terms and prices at https://surveyjs.io/licensing; this repository states no prices. |
| **Mailpit** v1.34.0 (`axllent/mailpit`) | Development mail catcher: a fake SMTP server with a web inbox. Runs as its own container. | MIT (image label `org.opencontainers.image.licenses`) | Free to use. Development only, see the notes below. |
| **ClamAV** 1.4.7 (`clamav/clamav`) | Virus scanner (`clamd`), run as an unmodified, separate container that the backend talks to over the network (TCP port 3310). | GPL-2.0 (upstream license, **not** verified locally: the image carries no license label or license file; verify at https://github.com/Cisco-Talos/clamav and https://docs.clamav.net) | Because it is an unmodified, separate program that this project only talks to over a socket, the GPL does not extend to this project's code. If you redistribute the ClamAV image yourself you take on the GPL's obligations (for example offering its source). See the notes below. |
| **Keycloak** 24.0.5 (`quay.io/keycloak/keycloak`) | Login, MFA, user management. Separate container; this project adds a realm import file and a login theme. | Apache-2.0 (image label) | Free to use and modify; keep license and notices when you redistribute. |
| **PostgreSQL** 16 (`postgres:16`) | Database, separate container. | PostgreSQL License (a permissive license; Debian's `/usr/share/doc/postgresql-16/copyright` inside the image states `License: PostgreSQL`; the image itself has no license label) | Free to use, including commercial; keep the notice. |
| **nginx** (`nginxinc/nginx-unprivileged:1.27-alpine`) | Serves the frontend and proxies `/api/`. Separate container. | nginx itself: BSD-2-Clause (not verifiable locally, verify at https://nginx.org/LICENSE). The Docker packaging in this image is labelled Apache-2.0 (image label). | Permissive; keep notices if you redistribute. |
| **Spring Boot 3.5.7 and the Spring ecosystem** (Spring Framework, Spring Security, Spring Data) | The backend framework. Packaged in the backend jar. | Apache-2.0 (`spring-boot-starter-parent` POM) | Permissive; keep license and notices when you redistribute. |
| **Hibernate ORM** 6.6.33 (via Spring Data JPA) | Persistence layer inside the backend jar. | LGPL-2.1-or-later (its Maven POM states "GNU Library General Public License v2.1 or later") | Used unmodified as a library. LGPL lets you use it from your own software; if you redistribute, keep its notices and let recipients replace the library. Verify at https://hibernate.org/orm/license/. |
| **Flyway** (community) 11.7.2, **PostgreSQL JDBC driver** 42.7.8 | Database migrations and database driver, inside the backend jar. | Flyway: Apache-2.0 (`META-INF/LICENSE.txt` in the jar). JDBC driver: BSD-2-Clause (its POM). | Permissive. |
| **Apache POI** 5.4.1 (`poi-ooxml`) | Writes the Excel export. Inside the backend jar. | Apache-2.0 (its POM) | Permissive. |
| **Eclipse Temurin JRE 21** (`eclipse-temurin:21.0.13_9-jre`) | Java runtime in the backend image. | GPL-2.0 **with Classpath Exception** (the JDK's own `legal/java.base/LICENSE` inside the image contains the "CLASSPATH" EXCEPTION TO THE GPL) | The Classpath Exception means programs that merely run on this runtime are not subject to the GPL. If you redistribute the image you must keep the notices in it. |
| **React 18.3.1, React DOM, React Router 6.30.6, TanStack Query 5.108.4** | The single-page application. Inside the frontend bundle. | MIT (`node_modules/*/package.json`) | Free to use; keep the notice. |
| **`oidc-client-ts`** 3.5.0 | OpenID Connect login in the browser. | Apache-2.0 (`package.json`) | Permissive. |
| **Vite** 7.1.0, TypeScript, Vitest, Testing Library | Build and test tools (development only, not in the runtime). | MIT for Vite (`package.json`); verify the others in `frontend/package.json` or at their sites | Only relevant to developers. |
| **Playwright** (`@playwright/test` 1.65.1) | End-to-end tests only; never shipped. | Apache-2.0 (`package.json`) | Test-only. |
| **Docker Desktop** | Runs the containers on macOS and Windows. | Proprietary, under the Docker Subscription Service Agreement. Free for personal use, education, non-commercial open source projects, and for commercial use in companies with fewer than 250 employees and less than US $10 million in annual revenue (as stated at https://www.docker.com/pricing/faq/ when this was written); a paid subscription is required for larger organisations. Check Docker's current terms before relying on this. | Large companies need a paid subscription for Docker Desktop. **Docker Engine** on Linux is Apache-2.0 and has no such restriction. |

For the frontend, `npm ls --omit=dev --all` lists 19 runtime packages (16 MIT, one Apache-2.0 and the two commercial
SurveyJS Creator packages), checked from each package's `package.json` on this repository's lock file.

### SurveyJS Survey Creator: license key and trial mode

- **What is free and what is not.** `survey-core` and `survey-react-ui` (the part that renders and collects answers) are MIT.
  The Creator (`survey-creator-core`, `survey-creator-react`, the visual form designer used on the RFI page) is
  commercial. SurveyJS licenses it per developer; for any commercial use you need a license, see
  https://surveyjs.io/licensing for the current terms and the details on who needs a seat.
- **What happens without a key.** The Creator runs in trial mode and shows a trial banner. That is how a fresh install behaves.
- **How a key is wired in.** The compose file passes `VITE_SURVEYJS_LICENSE_KEY` (from your `.env`, empty by default;
  `scripts/gen-env.sh` creates the empty line) to the frontend image as a build argument
  (`frontend/Dockerfile` `ARG VITE_SURVEYJS_LICENSE_KEY` and `ENV`). `frontend/src/components/SurveyCreatorPanel.tsx` reads
  `import.meta.env.VITE_SURVEYJS_LICENSE_KEY` and calls `setLicenseKey(...)` only when it is not empty.
- **To use your key:** put it in `.env` as `VITE_SURVEYJS_LICENSE_KEY=<your key>` (or pass it on the command line), then
  rebuild the frontend image and restart it:

      docker compose -p rfi-portal --profile app build frontend
      docker compose -p rfi-portal --profile app up -d frontend

- **The key ends up in the JavaScript you ship.** Vite bakes it into the frontend bundle at build time, so anyone who can open
  the site can read it in the browser. That is how SurveyJS keys work, but it means: never commit the key (`.env` is
  git-ignored; keep it that way), never put it in an issue or a screenshot, and do not publish a frontend image built with it.

### Mailpit is for development only

Mailpit accepts any email and shows it in a web page; it never delivers anything. For real email, replace it with a real
SMTP server: set `MAIL_HOST` and `MAIL_PORT` on the `backend` service (environment variables read by `application.yml`;
`RFI_MAIL_FROM` sets the sender address) and change the `smtpServer` block (host, port, from, authentication, TLS) of the
Keycloak realm, because Keycloak sends the set-password and verification emails itself. See
[docs/configuration.md](docs/configuration.md). Note that the backend currently reads host and port (and timeouts), not an
SMTP user name or password, so a provider that requires authentication needs additional configuration work. The Mailpit web
UI (port 8025) shows every email, including password-setup links, and has no login: it must never be exposed to a network.
This stack binds it to `127.0.0.1` only.

### ClamAV: license, signature updates and resources

- ClamAV runs here as an unmodified container image and the backend talks to it over TCP (`INSTREAM`), so its GPL-2.0 does not
  extend to this project's code (see the table: not verified locally; verify at the upstream address).
- Its virus definitions are downloaded by `freshclam` from ClamAV's public mirrors on first start and then regularly. That is
  fine for a single install. If you run many instances or restart them often, use a **private mirror** and respect the
  mirrors' rate limits; excessive downloads can get an address blocked. See https://docs.clamav.net.
- It needs a lot of memory: the compose file caps it with `mem_limit: 3g`, about 1 GB was in use on the test machine.
- **Scanning is required**: the backend rejects uploads when it cannot reach ClamAV (503) and refuses to start with scanning
  disabled unless the Spring profile is `dev` or `test` or `RFI_CLAMAV_ALLOW_DISABLED=true` is set deliberately. See
  [Virus scanning (ClamAV)](#virus-scanning-clamav).

### Docker Desktop

Docker Desktop is free for personal use, education, non-commercial open source and small businesses, and needs a paid
subscription for larger organisations (current thresholds: https://www.docker.com/pricing/faq/). If that is a problem
for you, use Docker Engine on Linux, or another container runtime that supports Compose.

### This project's own license (MIT)

The code and documentation in this repository are under the MIT License ([LICENSE](LICENSE)). Anyone who copies, modifies
or redistributes them (including in a product) must keep the copyright notice and the license text with the copies. The MIT
License covers only this repository's own files; it does not relicense the third-party software above, which stays under
its own terms, and it gives you no SurveyJS Creator license.

### Generating a full dependency license inventory

This summary names the main components, not every transitive dependency. To produce a complete list without adding
anything to the project:

- Frontend: `cd frontend && npm ls --all` for the tree, and `npx license-checker --summary` (downloaded on demand, not a
  project dependency) or `npm view <package> license` for a single package.
- Backend: `cd backend && ./mvnw dependency:list` (or `dependency:tree`) for the artifacts; each artifact's POM or the
  `META-INF` folder of its jar states its license. A scanner such as the CycloneDX Maven plugin
  (`./mvnw org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom`, resolved on demand) produces an SBOM.
- Container images: `docker image inspect <image> --format '{{json .Config.Labels}}'` shows the
  `org.opencontainers.image.licenses` label where the publisher sets one; each image's operating-system packages have their
  own licenses (for example `/usr/share/doc/*/copyright` on Debian-based images). `docker sbom <image>` (where available)
  or a scanner such as Syft or Trivy lists all packages.

## Architecture

```mermaid
flowchart TB
  browser["Browser"] -->|"127.0.0.1:5173"| fe["frontend: nginx + SPA"]
  browser -->|"127.0.0.1:8180"| kc["Keycloak 24"]
  fe -->|"/api/"| be["backend: Spring Boot"]
  be --> pg[("PostgreSQL 16")]
  be -->|"JWKS, admin API"| kc
  be -->|"scan uploads"| clam["ClamAV"]
  be -->|"SMTP"| mail["Mailpit"]
  kc -->|"SMTP"| mail
```

Detailed deployment diagram: [docs/diagrams/system-architecture.png](docs/diagrams/system-architecture.png).

## Documentation

Full index: [docs/README.md](docs/README.md).

- [Architecture and diagrams](docs/architecture.md)
- [Domain model and state machines](docs/domain-model.md)
- [Roles and permissions](docs/roles-and-permissions.md)
- [API reference](docs/api-reference.md)
- [Events, jobs and emails](docs/events-jobs-and-emails.md)
- [Configuration](docs/configuration.md)
- [Development guide](docs/development.md)

The documentation index is [docs/README.md](docs/README.md). The rest of this README covers the local environment,
deployment details, virus scanning, backend and frontend commands, and security operations.

## Local environment

    scripts/gen-env.sh       # once: random per-install secrets in .env, the realm import file, DEFAULTS.md
    docker compose up -d     # Postgres :5432, Keycloak :8180, Mailpit (SMTP 1025, UI http://localhost:8025), ClamAV :3310

No password, TOTP secret or client secret is committed. `scripts/gen-env.sh` (bash, python3, openssl) generates them per
install and never overwrites a value that already exists in `.env`. It also writes `keycloak/generated/rfi-realm.json`
(the realm import file: `keycloak/rfi-realm.template.json` plus the generated secrets and the seeded users), and a local,
untracked `DEFAULTS.md` that lists the generated accounts, the Keycloak admin console login and the authenticator secret.
Realm `rfi` has one user per realm role: `sme`, `legal`, `vendor`, `admin`. `sme`, `legal` and `admin` also need a
one-time code, see "Security & operations". `--import-realm` only imports a realm that does not exist yet. Keycloak stores its data in the database `keycloak` of the same Postgres (role `keycloak`, password `KEYCLOAK_DB_PASSWORD`, created by the one-shot `keycloak-db-init` service), so users survive container recreation; after changing the template or re-running the generator with `--rotate`, run `scripts/reset-keycloak.sh` (users created since are lost).
The backend authenticates to Keycloak with the service-account client `rfi-portal-backend` (a generated secret in `.env`).
To run the backend from Maven: `set -a; source .env; set +a` first (it needs `RFI_CRYPTO_KEY`, `KEYCLOAK_ADMIN_CLIENT_SECRET`
and `DB_PASSWORD`, which is the `POSTGRES_PASSWORD` value), then `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`.

### Keycloak theme

The login pages (sign-in, one-time code, set/update password, verify email, TOTP enrolment, error and logout pages) use the
FirstRFP theme in `keycloak/themes/firstrfp/login/` (`realm.loginTheme = firstrfp`). It extends Keycloak 24's stock
`keycloak.v2` (PatternFly 5) theme with `resources/css/firstrfp.css` plus a logo, favicon and ridge background, and overrides one FreeMarker
template, `login.ftl`, to add "New supplier? Register your company" below the form (it links to `<Base URL of client rfi-portal-spa>/register`). The colour tokens are copies of the SPA's `frontend/src/styles/theme.css` (a vitest test fails if
they drift). The login pages follow the **operating system's light/dark preference** (`prefers-color-scheme`): Keycloak is
another origin than the SPA, so the SPA's own toggle choice cannot be shared. No JavaScript, no remote fonts or images.

Editing: the directory is bind-mounted read-only into the container and `start-dev` disables theme caching, so a CSS edit
shows on a browser reload. Changing `theme.properties` or `messages/` also needs only a reload in dev; changing the realm
JSON (e.g. `loginTheme`) needs `scripts/reset-keycloak.sh` (re-imports the realm from the generated `keycloak/generated/rfi-realm.json`; seeded users return, users created since are lost). Only the email
templates are not themed (Keycloak's default emails are sent).

## Deploy to Docker Desktop

The step-by-step installation (requirements, `scripts/gen-env.sh`, `docker compose -p rfi-portal --profile app up --build -d`,
first sign-in, troubleshooting, stop/update/reset) is in
[Install and run from scratch](#install-and-run-from-scratch-step-by-step-for-beginners). Licensing of Docker Desktop and of
the other components: [Third-party software and licensing](#third-party-software-and-licensing). This section keeps the
operational details. The stack (Postgres, Keycloak, Mailpit, ClamAV, backend, frontend) is a **DEV-grade deployment, not
production-ready** (see the end of this section). `docker compose up -d` without `--profile app` starts only the
infrastructure for local development.

All published ports (5173 app, 8180 Keycloak, 8025/1025 Mailpit, 5432 Postgres, 3310 ClamAV) are bound to 127.0.0.1 only
(reachable from this machine, not from the LAN). Mailpit and the Keycloak admin console must never be exposed to a network.
The backend API is not published; it is reachable only through http://localhost:5173/api/. The seeded users `vendor`,
`sme`, `legal`, `admin` (generated password and authenticator secret) are described in your local, untracked `DEFAULTS.md`.

Rate limiting: nginx overwrites `X-Forwarded-For` with the connecting address (client-supplied values are never
forwarded) and the backend trusts forwarded headers only from the Docker bridge range (`RFI_TRUSTED_PROXIES`, default
`172.16.0.0/12`). Docker Desktop NATs host and LAN clients to one gateway IP, so in this dev deployment the per-IP limiter
(e.g. public vendor registration) behaves as one global bucket. It is in memory: restart the backend to reset it.

Registering a new vendor: open http://localhost:5173 and click **Register your company as a supplier** (also linked from the sign-in page, target: the SPA client's Base URL in the realm), or go to http://localhost:5173/register directly; the "set your
password" email arrives in Mailpit (http://localhost:8025), and its link points at Keycloak on http://localhost:8180.

How tokens work across the container network: the browser sees Keycloak at `http://localhost:8180` (`KC_HOSTNAME_URL`
with `KC_HOSTNAME_STRICT_BACKCHANNEL=false`, so the token `iss` is `http://localhost:8180/realms/rfi`), while the backend fetches signing keys from
`http://keycloak:8080` (`KEYCLOAK_JWK_SET_URI`) and still requires `iss` to equal `KEYCLOAK_ISSUER_URI`. The backend's
Keycloak admin client uses the internal URL (`KEYCLOAK_ADMIN_BASE_URL`).

**ClamAV first boot:** the signature database is downloaded on the first start, which takes several minutes (the
healthcheck allows 6 minutes). The backend waits for ClamAV to be healthy, so the first `up` can take that long to
finish. Later starts are fast (`clamdb` volume).

**SurveyJS runs in trial mode** (the Survey Creator shows a trial banner) because `VITE_SURVEYJS_LICENSE_KEY` is empty.
The key is baked into the frontend at build time; how to supply one, and why the Creator needs a commercial license, is in
[SurveyJS Survey Creator: license key and trial mode](#surveyjs-survey-creator-license-key-and-trial-mode). The
Content-Security-Policy in `frontend/nginx.conf` / `frontend/security-headers.inc` allows only `'self'` scripts; the one
relaxation is `style-src 'unsafe-inline'` (React and SurveyJS inline styles).

Stop and clean up (details in the playbook's "Day-to-day use"):

    docker compose -p rfi-portal --profile app stop        # keeps everything; `start` resumes
    docker compose -p rfi-portal --profile app down        # removes containers, keeps volumes (Postgres, uploads, ClamAV database)
    docker compose -p rfi-portal --profile app down -v     # also deletes all volumes (data loss)

Keycloak keeps its users, credentials and realm settings in the database `keycloak` of the Postgres container (volume
`pgdata`), so they survive `down`/`up` and container recreation. `down -v` deletes that volume and therefore also all
Keycloak data. Back up both databases with `pg_dump` (`rfi` and `keycloak`, see the playbook table) and keep your `.env`.
The realm file is imported only once; to apply template or secret changes use `scripts/reset-keycloak.sh`.

More troubleshooting (the common cases are in the playbook):
- Postgres auth fails after regenerating `.env`: the database volume keeps the old password; use `down -v` or restore the old `.env`.
- Changed `keycloak/rfi-realm.template.json` or the generated secrets: run `scripts/gen-env.sh`, then `scripts/reset-keycloak.sh` (Keycloak imports the realm only once and keeps its data in Postgres; the reset drops that database and re-imports), then recreate the backend if the client secret changed.
- 401 from `/api/` with a valid login: check `docker compose -p rfi-portal logs backend` and that `KEYCLOAK_ISSUER_URI` matches the token `iss` exactly.

Not production-ready: seeded users with a shared generated password, plain http, a shared seeded TOTP secret, secrets in a
local `.env`, `start-dev` Keycloak with a realm of seeds, and the application connecting to Postgres as
the database owner. A production deployment needs TLS everywhere, secrets from an external secret store, a proper
Keycloak hostname configuration (`start`, not `start-dev`) and a realm without seeded users or secrets, a non-owner
database role for the application (migrations under a separate role), a real SMTP provider instead of Mailpit, and
regenerated SPA redirect URIs/CSP hosts for the real domain.

## Virus scanning (ClamAV)

Every upload (vendor documents, RFI attachments, response attachments) is scanned with ClamAV (clamd `INSTREAM`) before
anything is stored. An infected file is rejected (400); if clamd cannot be reached the upload is rejected too (503, fail
closed). The backend reads `RFI_CLAMAV_HOST` (default `localhost`), `RFI_CLAMAV_PORT` (default `3310`) and
`RFI_CLAMAV_ENABLED` (default `true`).

The `clamav` container downloads the signature database on its first start, which **can take several minutes**
(`docker compose ps` shows `healthy` when it is ready; uploads return 503 until then). The database is kept in the
`clamdb` volume, so later starts are fast. For local development without ClamAV set `RFI_CLAMAV_ENABLED=false` together with the `dev` profile: the backend
then logs a WARN at startup and does not scan anything. Never do this in production.

ClamAV is GPL-2.0 software run here as an unmodified, separate container; its licensing, signature-download etiquette and
memory needs are in [Third-party software and licensing](#third-party-software-and-licensing).

## Backend

    cd backend
    ./mvnw test              # requires Docker (Testcontainers Postgres)
    SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run   # 'dev' profile supplies dev-only RFI_CRYPTO_KEY and Keycloak client secret
    ./mvnw test -Dtest.excluded.groups=none -Dgroups=keycloak   # real-Keycloak tests; needs docker compose up -d keycloak mailpit
    ./mvnw test -Dtest.excluded.groups=keycloak -Dgroups=slow           # real clamd with the EICAR string; pulls clamav/clamav:1.4.7 and waits for freshclam (minutes)

## Frontend

    cd frontend
    cp .env.example .env.local   # optional; defaults match docker compose
    npm install
    npm run dev                  # http://localhost:5173, proxies /api to :8080
    npm test                     # Vitest
    npm run typecheck && npm run build

Login is OIDC (PKCE) against Keycloak realm `rfi`, client `rfi-portal-spa`; tokens are kept in sessionStorage only. UI roles come from `GET /api/me`.

## End-to-end tests

Playwright (chromium only) drives the **deployed** stack through real browsers: real Keycloak login with TOTP, real ClamAV scanning, real Mailpit e-mails and the real deadline job.

Prerequisites: the full stack is running (`docker compose --profile app up -d`: SPA on :5173, Keycloak :8180, Mailpit :8025, ClamAV, backend), and the local env file exists:

    cd frontend
    ../scripts/gen-env.sh                # writes the gitignored e2e/.env.local (seed password, TOTP secret, URLs)
    npm install
    npm run e2e:install                  # downloads chromium (binaries are not committed)
    npm run e2e                          # whole suite; about 2 to 3 minutes (the deadline auto-close scenario waits for the 60 s backend job)

The seeded password and the TOTP secret are read only from `frontend/e2e/.env.local` (written by `scripts/gen-env.sh`) or real environment variables; the config fails with a clear message when one is missing. Passwords of users the tests create are random per run.

Scenarios: A public page and theme (`public.spec.ts`), B to G one serial vendor/RFI lifecycle (`lifecycle.spec.ts`: self-registration via the Mailpit link, vetting uploads and Legal qualification, authoring/return/approval/publish, response draft/submit/export/revise/withdraw, clarification and addendum, deadline auto-close), H admin (`admin.spec.ts`), I security checks (`security.spec.ts`). Any CSP violation or unhandled page error fails a test.

What it creates in the dev database (unique per run, nothing is cleaned up): 1 vendor (registered, qualified), 3 question-bank items, 2 RFIs (one published and answered, one auto-closed), 1 addendum, 1 clarification, 1 internal SME user (its set-password mail is never completed). It does not depend on a clean database.

Rate limit: the registration endpoint allows 5 requests per hour per client IP (in memory), and one run uses exactly one registration. After repeated runs you may get 429; restart only the backend container (`docker compose -p rfi-portal --profile app restart backend`) to reset the limiter. Debug aid: `E2E_RESUME=1 npm run e2e` reuses the vendor of the previous run (kept in the OS temp dir) and skips scenarios B and C.

TOTP codes cannot be reused, so each account logs in once per file and the suite waits for the next 30 s window when needed (the last used window is remembered in the OS temp dir).

Reports: `npx playwright show-report` opens `frontend/playwright-report/` (HTML; failure screenshots, traces on retry); raw output is in `frontend/test-results/`. Both are gitignored.

## Security & operations

### MFA (Keycloak)

The realm's browser flow is the custom `browser-role-otp` (a copy of the default flow). After username and password, users
holding `sme_role`, `legal_role` or `admin_role` must enter a TOTP code (TOTP, HmacSHA1, 6 digits, 30 s). Vendors
(`vendor_role`) are not forced to use OTP. A user with an internal role who has no authenticator yet is made to enrol one
at login (they are not let through). The OR over the three roles is built from three conditional subflows, each
requiring its own role and the absence of the earlier ones, so a user with several roles is asked once.
New internal users created by an admin (Users page) get the required actions `VERIFY_EMAIL`, `UPDATE_PASSWORD` and
`CONFIGURE_TOTP`, so they enrol an authenticator at first login.

**DEV ONLY:** the seeded `sme`, `legal` and `admin` users carry a pre-provisioned TOTP credential with one random secret
per install (generated by `scripts/gen-env.sh`; the base32 secret, `otpauth://` URIs and, when `qrencode` or the python
`qrcode` module is available, QR codes are in your local `DEFAULTS.md` and `local-defaults/`). Add it to an authenticator
app or generate codes with any TOTP tool such as `oathtool`. `vendor` has no authenticator. Never import the generated
realm file into a real environment: build a production realm without seeded users or credentials.

### Sessions, tokens, passwords

Browser SSO sessions are cookie-based: after the first login (with OTP) the Keycloak SSO cookie lets the SPA obtain new
tokens silently until the idle (30 min) or maximum (10 h) limit, without asking for OTP again. Changing a user's roles
or disabling them ends their sessions. Direct grants (password grant) are disabled for the realm's `admin-cli` and SPA
clients, because the direct-grant flow only asks for OTP when the user already has one and would bypass the browser
flow. As a second line of defence the API only accepts access tokens whose `azp` claim is in `rfi.security.allowed-azp`
(env `RFI_ALLOWED_AZP`, default `rfi-portal-spa`); tokens of `admin-cli`, service accounts or any other client are rejected.

Access token 5 min, SSO session idle 30 min, SSO session maximum 10 h. Brute-force detection is on (5 failures, then a
wait that grows by 60 s per failure up to 15 min). Realm password policy: `length(12) and notUsername`. The generated seed
password (20 random characters) satisfies it and is imported as a plain-text credential, which Keycloak hashes on import. `sslRequired` is `none` in the dev realm; production must use `external` (or
`all`) and terminate TLS in front of Keycloak and the API, which is a deployment concern.

### Security headers and CORS

Every API response carries `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`,
`X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`,
`Permissions-Policy: geolocation=(), microphone=(), camera=()` and `Cache-Control: no-cache, no-store, ...`
(a controller that sets its own cache headers keeps them). `Strict-Transport-Security` (1 year, includeSubDomains) is
sent only when the request is secure; behind a TLS-terminating proxy set `server.forward-headers-strategy=framework`
so Spring sees it as https.

CORS allows only `rfi.cors.allowed-origins` (env `RFI_CORS_ALLOWED_ORIGINS`, comma separated); empty means the origin of
`rfi.public-base-url` (`http://localhost:5173` in dev). Methods GET, POST, PUT, DELETE, OPTIONS; headers Authorization,
Content-Type, Accept; no credentials (the API uses bearer tokens, never cookies); preflight cache 1 h. Other origins get
no `Access-Control-Allow-Origin` header (403).

### Append-only audit log

`audit_log` rows cannot be updated, deleted or truncated: database triggers (migration V8) raise
`audit_log is append-only`. The table owner or a superuser can still disable the triggers, so in production run the
application with a non-owner database role that only has INSERT and SELECT on `audit_log` (and the DML it needs
elsewhere), and run Flyway migrations with a separate owner role.

### Retention

A daily job (`rfi.retention.enabled`, default true; `rfi.retention.job-interval`, default 24h; guarded by a Postgres
advisory lock so several instances do not overlap) applies:

- `rfi.retention.rejected-vendor-documents-years` (default 2): the vendor documents and response attachments of vendors
  rejected longer than that (measured from `vendors.rejected_at`) are deleted, rows and stored files; audit
  `RETENTION_DOCUMENTS_PURGED`. The vendor record itself is kept.
- `rfi.retention.closed-rfi-years` (default 7): closed RFIs older than that (from `closed_at`) are only flagged
  `purge_eligible = true` (audit `RETENTION_FLAGGED`). Nothing is deleted automatically in v1.
- `rfi.retention.orphan-attachment-days` (default 30): response attachments older than that which neither the draft nor
  the submitted answers of the uploader's response refer to (`attachment:<id>`) are deleted (audit `ATTACHMENT_SWEPT`).

### Virus scanning is required

ClamAV must run in every real environment. With `RFI_CLAMAV_ENABLED=false` the backend refuses to start unless the active
Spring profile is `dev` or `test`, or `RFI_CLAMAV_ALLOW_DISABLED=true` is set explicitly (a deliberate, logged decision).

## License

This project is released under the [MIT License](LICENSE). The license covers this repository's own code and documentation.
Third-party dependencies keep their own licenses; in particular SurveyJS Survey Creator (the form designer) is commercial
software that runs here in trial mode. See [Third-party software and licensing](#third-party-software-and-licensing).
