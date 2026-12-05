# Project 3 — Build the Jenkins CI/CD Pipeline Yourself (From Scratch)

> **Platform:** Windows 10/11 + Docker Desktop (Linux containers)
> **Shell:** PowerShell (all commands are PowerShell unless noted)
> **Goal:** You type every command, click every setting, and understand *why*.

This guide rebuilds the whole project from zero. If you follow it in order and pass
each **Checkpoint**, you will end with:

- Jenkins controller + a dedicated Linux build agent
- A pipeline that tests, scans, builds, pushes, deploys and smoke-tests an app
- Images published to your own **Docker Hub** account
- The app running in **Kubernetes** (Docker Desktop)

---

## 0. How to use this guide

1. Do **one phase at a time**. Don't skip checkpoints.
2. If a command fails, jump to [Troubleshooting](#troubleshooting-cookbook).
3. **Never** paste passwords/tokens into chat, code, or Git. Put them in Jenkins or a temp file.
4. Keep a terminal open in the repo folder:

```powershell
cd "C:\Users\NILESH\Documents\DevOps Projects\project-03-jenkins-cicd-pipeline"
```

**Time estimate:** 2–4 hours the first time. Most of it is waiting for downloads.

---

## 1. What you are building (and why)

```text
┌──────────┐   git push / manual   ┌────────────────────┐
│  GitHub  │ ────────────────────► │  Jenkins Controller│  orchestrates only
└──────────┘                       └─────────┬──────────┘
                                             │ schedules job on label linux-docker
                                   ┌─────────▼──────────┐
                                   │  Jenkins Agent     │  runs: python, docker,
                                   │  (Linux container) │  kubectl, trivy, git
                                   └─────┬────────┬─────┘
                                         │        │
                        docker build/push│        │kubectl set image
                                         ▼        ▼
                                 ┌──────────┐  ┌───────────────┐
                                 │Docker Hub│  │  Kubernetes   │
                                 │  (images)│  │ (runs the app)│
                                 └──────────┘  └───────┬───────┘
                                                       │ HTTP /health
                                                       ▼
                                                ┌─────────────┐
                                                │ Flask app   │
                                                └─────────────┘
```

Key ideas:

- **Controller does not build.** Builds run on the **agent**, so a bad build cannot
  compromise the Jenkins controller. That is why controller executors are set to `0`.
- **Agent talks to Docker through the host's socket.** The agent container mounts
  `/var/run/docker.sock`, so `docker build`/`push` use Docker Desktop's engine.
- **Images are immutable.** Every build is tagged with the short Git commit SHA
  (e.g. `00a2a77`), never only `latest`.
- **Security gates fail the build.** Trivy exits non-zero on fixable HIGH/CRITICAL CVEs.

---

## 2. Repo map

| Path | What it does |
|---|---|
| `Jenkinsfile` | The pipeline (all stages) |
| `vars/smokeTest.groovy` | Shared library step: HTTP smoke test via the app pod |
| `vars/tagImage.groovy` | Shared library helper: builds the image tag |
| `app/app.py` | Flask app: `/`, `/health`, `/ready` on port 8080 |
| `app/test_app.py` | pytest unit tests |
| `app/Dockerfile` | App image (non-root UID 10001, security updates) |
| `app/requirements.txt` | Python deps (Flask, gunicorn) |
| `Dockerfile.agent` | Jenkins agent image (docker CLI, kubectl, trivy, python, git) |
| `docker-compose.lab.yml` | Jenkins + local registry + optional agent/Sonar |
| `k8s/deployment.yaml` | Kubernetes Deployment (2 replicas, probes) |
| `k8s/service.yaml` | ClusterIP Service :80 → :8080 |
| `config/trivy.yaml` | Trivy policy (HIGH/CRITICAL, ignore unfixed, skip .venv) |
| `config/sonar-project.properties` | SonarQube settings (optional) |
| `docs/failure-injection-lab.md` | 6 failure drills |

`app/.venv`, `app/__pycache__`, `.env` are **gitignored** — never commit them.

---

## 3. Prerequisites

Install/verify these first:

```powershell
docker version
docker compose version
git --version
kubectl version --client
```

You also need:

- A **GitHub** account (this repo is public: `nileshkatalkar/jenkins-cicd-pipeline`)
- A **Docker Hub** account (username: `nileshkatalkar`)
- Docker Desktop running (whale icon steady), WSL2 backend, at least ~6–8 GB RAM free

---

## 4. Phase 0 — Optional: reset to a clean slate

**Skip this if you want to keep the current working setup.**
Do it if you want to practice every step yourself.

> ⚠️ `-v` deletes Jenkins jobs, credentials, and the local registry data.

```powershell
# stop and delete the lab containers + volumes
docker compose -f docker-compose.lab.yml --profile agent down -v

# delete the Kubernetes objects
kubectl delete -f k8s/ --ignore-not-found

# optional: remove the locally built images
docker rmi jenkins-agent-lab:latest jenkins-demo-app:local 2>$null
```

You do **not** need to delete the GitHub repo or Docker Hub repo.

✅ **Checkpoint:** `docker ps -a` shows no `jenkins-controller`, `jenkins-agent-linux`
or `local-registry` containers.

---

## 5. Phase 1 — Get the code

If you already have the folder, just `cd` into it. Otherwise:

```powershell
cd "$env:USERPROFILE\Documents\DevOps Projects"
git clone https://github.com/nileshkatalkar/jenkins-cicd-pipeline.git
cd jenkins-cicd-pipeline
```

✅ **Checkpoint:** `Get-ChildItem` shows `Jenkinsfile`, `app`, `k8s`, `vars`,
`docker-compose.lab.yml`.

---

## 6. Phase 2 — Start Jenkins (and the optional local registry)

```powershell
docker compose -f docker-compose.lab.yml up -d jenkins registry
docker ps --filter name=jenkins-controller --filter name=local-registry
```

Wait ~30–60 seconds, then read the one-time admin password:

```powershell
docker exec jenkins-controller cat /var/jenkins_home/secrets/initialAdminPassword
```

Open <http://localhost:8080>:

1. Paste the initial admin password.
2. Choose **Install suggested plugins** (fast path). Wait for it to finish.
3. Create the first admin user (remember the password!) or keep using `admin`.
4. Keep the default Jenkins URL (`http://localhost:8080/`).

Then harden + configure the controller:

5. **Manage Jenkins → Security**
   - Authorization: **Logged-in users can do anything** (fine for a local lab; use
     Matrix/RBAC in real life).
   - Save.
6. **Manage Jenkins → Nodes → Built-In Node → Configure**
   - **Number of executors: `0`** → Save.
   - This forces all builds onto the agent.
7. **Manage Jenkins → Plugins → Available**, install if missing:
   - Pipeline, Git, GitHub, Credentials Binding, Workspace Cleanup,
     Matrix Authorization Strategy.

✅ **Checkpoint:** You can log in at http://localhost:8080, and the dashboard shows
**0 executors** for the built-in node.

---

## 7. Phase 3 — Create the build agent

### 7.1 Build the agent image

```powershell
docker build -f Dockerfile.agent -t jenkins-agent-lab:latest .
```

This installs Docker CLI, kubectl, Trivy, Python, and Git into the Jenkins inbound-agent image.

### 7.2 Create the node in Jenkins

**Manage Jenkins → Nodes → + New Node**

- Node name: **`linux-docker`**
- Type: **Permanent Agent** → Create
- Configure:
  - Number of executors: **`1`**
  - Remote root directory: **`/home/jenkins/agent`**
  - Labels: **`linux-docker`**
  - Usage: **Only build jobs with label expressions matching this node**
  - Launch method: **Launch agent by connecting it to the controller**
  - Availability: **Keep this agent online as much as possible**
- Save.

Open the `linux-docker` node page and copy the **secret** from the connection command
(the value after `-secret`).

### 7.3 Put the secret in `.env`

Create a file named `.env` in the repo root (it is gitignored):

```text
JENKINS_AGENT_SECRET=paste-the-secret-here
```

> Never commit `.env`. If it leaks, remove the node and create a new one (new secret).

### 7.4 Start the agent

```powershell
docker compose -f docker-compose.lab.yml --profile agent up -d --build
docker logs --tail 30 jenkins-agent-linux
```

Why the compose file has these settings (already done for you, but understand them):

- `volumes: /var/run/docker.sock:/var/run/docker.sock` → agent can build/push images.
- `group_add: ["0"]` → Docker Desktop exposes the socket as `root:root`, so the
  non-root `jenkins` user needs group `0` to use it.
- `JENKINS_URL=http://jenkins:8080` → internal compose network name.
- `JENKINS_AGENT_WORKDIR=/home/jenkins/agent` → must match the node's remote root.

✅ **Checkpoint:** **Manage Jenkins → Nodes** shows `linux-docker` **online**.
Verify the tools inside the agent:

```powershell
docker exec jenkins-agent-linux sh -c "docker version --format '{{.Server.Version}}'; kubectl version --client; python3 --version; trivy --version; git --version"
```

---

## 8. Phase 4 — Kubernetes (Docker Desktop)

### 8.1 Enable Kubernetes

Docker Desktop → **Settings → Kubernetes → Enable Kubernetes → Apply & Restart**.
Wait until it is green.

```powershell
kubectl config use-context docker-desktop
kubectl get nodes
```

✅ **Checkpoint:** one node `desktop-control-plane` is `Ready`.

### 8.2 Create a kubeconfig the agent container can use

The normal kubeconfig points at `https://127.0.0.1:<port>`. Inside the agent container,
`127.0.0.1` is the container itself, not your machine. We make a copy that points at
`host.docker.internal` and skips TLS verification for the lab.

```powershell
$dst = "$env:LOCALAPPDATA\Temp\opencode\kubeconfig-lab.yaml"
New-Item -ItemType Directory -Force (Split-Path $dst) | Out-Null
Copy-Item "$env:USERPROFILE\.kube\config" $dst -Force

$server = kubectl config view --minify -o jsonpath="{.clusters[0].cluster.server}"
$port   = ([uri]$server).Port

kubectl --kubeconfig $dst config set-cluster docker-desktop `
  --server="https://host.docker.internal:$port" `
  --insecure-skip-tls-verify=true

kubectl --kubeconfig $dst config unset clusters.docker-desktop.certificate-authority-data
```

Test it *from the agent image* (this is exactly what the pipeline will do):

```powershell
docker run --rm -e KUBECONFIG=/k -v "${dst}:/k" jenkins-agent-lab:latest kubectl get nodes
```

✅ **Checkpoint:** the command prints your `desktop-control-plane` node.
Keep `$dst` — you will upload it as a Jenkins credential in Phase 5.

> Security note: this lab kubeconfig contains client certs and is **insecure** by design.
> Never commit it. Delete it after uploading to Jenkins.

---

## 9. Phase 5 — Jenkins credentials

**Manage Jenkins → Credentials → System → Global credentials (unrestricted) → Add Credentials**

### 9.1 `dockerhub-creds` — push images to Docker Hub

1. Create a Docker Hub **Personal Access Token**:
   <https://hub.docker.com/settings/security> → **New Access Token** →
   description `jenkins-lab`, permissions **Read & Write** → Copy.
2. In Jenkins: **Kind: Username with password**
   - Username: `nileshkatalkar`
   - Password: the token
   - ID: **`dockerhub-creds`**
   - Description: `Docker Hub - nileshkatalkar`
   - Create.

### 9.2 `kubeconfig-lab` — let the agent talk to Kubernetes

- **Kind: Secret file**
- ID: **`kubeconfig-lab`**
- File: `%LOCALAPPDATA%\Temp\opencode\kubeconfig-lab.yaml`
- Create.

After creating it, delete the temp file:

```powershell
Remove-Item "$env:LOCALAPPDATA\Temp\opencode\kubeconfig-lab.yaml" -Force
```

### 9.3 Optional `registry-creds`

Only needed if you use the local registry (`127.0.0.1:5001`) or GHCR.
- **Kind: Username with password**
- ID: **`registry-creds`**
- Local registry has no auth, so `test` / `test` is fine.

✅ **Checkpoint:** three credentials visible; `dockerhub-creds` and `kubeconfig-lab`
definitely exist.

---

## 10. Phase 6 — Register the shared library

The repo has reusable steps in `vars/` at the repo root.

**Manage Jenkins → System → Global Trusted Pipeline Libraries → Add**

- Name: **`devops-shared-lib`**
- Default version: **`main`**
- Load implicitly: **unchecked**
- Retrieval method: **Modern SCM**
- Source: **Git**
- Project Repository: `https://github.com/nileshkatalkar/jenkins-cicd-pipeline.git`
- Credentials: **none** (public repo)
- Save.

Why: `@Library('devops-shared-lib') _` at the top of the Jenkinsfile loads
`vars/smokeTest.groovy` and `vars/tagImage.groovy`. Global libraries run trusted
(not sandboxed), which is why `kubectl`/`docker` shell steps work.

✅ **Checkpoint:** the library appears in the list with version `main`.

---

## 11. Phase 7 — Create the pipeline job

**New Item → Pipeline → name `jenkins-cicd-pipeline` → OK**

Under **Pipeline**:

- Definition: **Pipeline script from SCM**
- SCM: **Git**
- Repository URL: `https://github.com/nileshkatalkar/jenkins-cicd-pipeline.git`
- Credentials: **none** (public)
- Branch Specifier: **`*/main`**
- Script Path: **`Jenkinsfile`**
- Save.

✅ **Checkpoint:** the job page has a **Build Now** button.

---

## 12. Phase 8 — First build

### 12.1 Push a bootstrap image (so the Deployment has something to run)

```powershell
docker login docker.io -u nileshkatalkar
docker build -t docker.io/nileshkatalkar/jenkins-demo-app:latest ./app
docker push docker.io/nileshkatalkar/jenkins-demo-app:latest
```

### 12.2 Create the Kubernetes objects

```powershell
kubectl apply -f k8s/
kubectl rollout status deployment/jenkins-demo-app --timeout=120s
kubectl get pods -l app=jenkins-demo-app
```

> The pipeline uses `kubectl set image`, so the Deployment must already exist.

### 12.3 Run the pipeline

Click **Build Now** (the first run uses the defaults in the Jenkinsfile).

Watch the stages in **Stage View** or the console. Expected stages:

| Stage | What it proves |
|---|---|
| Checkout | Git + commit SHA |
| Unit Test | pytest passes |
| Quality Gate (SonarQube) | skipped unless `RUN_SONAR=true` |
| Security Scan (Filesystem) | Trivy on source |
| Build Image | `docker build` with SHA tag |
| Security Scan (Image) | Trivy on the image |
| Publish Image | `docker login` + `docker push` |
| Production Approval | skipped for `staging` |
| Deploy to Kubernetes | `kubectl set image` + rollout wait |
| Smoke Test | HTTP check through the Service |

Verify the result outside Jenkins:

```powershell
kubectl get deployment jenkins-demo-app -o jsonpath="{.spec.template.spec.containers[0].image}"
kubectl get pods -l app=jenkins-demo-app
```

The image should be `docker.io/nileshkatalkar/jenkins-demo-app:<short-sha>`, and pods
`2/2 Running`. Check Docker Hub → your repo → **Tags**: the new SHA tag is there.

✅ **Checkpoint:** build is **SUCCESS**, pods are `2/2`, Docker Hub has the SHA tag.

---

## 13. Phase 9 — Understand the Jenkinsfile

Open `Jenkinsfile` and read it alongside this:

- `@Library('devops-shared-lib') _` → load `vars/*.groovy`.
- `agent { label 'linux-docker' }` → run on your agent (not the controller).
- `options { ... }` → keep 15 builds, 20-min timeout, no concurrent builds.
- `parameters { ... }` → `TARGET_ENV`, `RUN_SONAR`, `REGISTRY`.
  > Declarative parameters appear in the UI **after the first run**. That is why the
  > first "Build Now" uses defaults.
- `environment { ... }` → `IMAGE = <registry>/jenkins-demo-app:<short-sha>`.
- **Unit Test** → creates a venv and runs `pytest`.
- **Security Scan (Filesystem)** → `trivy fs --config config/trivy.yaml app/`.
- **Build Image** → `docker build -t "$IMAGE" .` inside `app/`.
- **Security Scan (Image)** → `trivy image ... "$IMAGE"`.
- **Publish Image** → `docker login "$REGISTRY_HOST"` then `docker push "$IMAGE"`.
  `REGISTRY_HOST` is the first path segment (`docker.io`), while `REGISTRY` includes
  the namespace (`docker.io/nileshkatalkar`).
- **Production Approval** → only when `TARGET_ENV=production` and on `main`.
- **Deploy to Kubernetes** → `kubectl set image` + `rollout status`.
- **Smoke Test** → `smokeTest(...)` from `vars/`.
- **post { always }** → `docker logout` + `cleanWs()`.

Why the image tag uses the commit SHA: you can always map a running container back to
exact source code, and Kubernetes sees a new tag so it actually pulls the new image.

---

## 14. Phase 10 — Production approval run

1. The job now shows **Build with Parameters**.
2. Set `TARGET_ENV = production`, keep `REGISTRY = docker.io/nileshkatalkar`.
3. Build. The pipeline pauses at **Production Approval**.
4. Click the stage → **Approve** (or Abort to test the failure path).
5. It deploys and smoke-tests the same way.

✅ **Checkpoint:** you approved a production deploy and the rollout finished.

---

## 15. Phase 11 — Failure drills (do at least 3)

Open `docs/failure-injection-lab.md`. Suggested order and what to look for:

1. **Missing credential** — delete `dockerhub-creds`, rebuild → `Publish Image` fails
   cleanly and **no secret is printed** in the console. Recreate it.
2. **Bad image tag** — in Jenkins, run a build, then temporarily set the deployment to
   a fake tag:
   ```powershell
   kubectl set image deployment/jenkins-demo-app app=docker.io/nileshkatalkar/jenkins-demo-app:broken999
   kubectl rollout status deployment/jenkins-demo-app --timeout=30s
   kubectl describe pod -l app=jenkins-demo-app    # look for ImagePullBackOff
   kubectl rollout undo deployment/jenkins-demo-app
   ```
3. **Broken readiness probe** — change `/ready` to return 500 in `app/app.py`, commit,
   rebuild. Pods stay `0/1`, `rollout status` times out. Fix and rebuild.
4. **Agent offline** — `docker stop jenkins-agent-linux`, trigger a build. It queues
   waiting for `linux-docker`. Start it again.
5. **Trivy finds a CVE** — temporarily remove the `apt-get upgrade` line from
   `app/Dockerfile` and rebuild; the image scan fails the build.
6. **Rollback** — `kubectl rollout undo deployment/jenkins-demo-app` and confirm the
   previous SHA image is running again.

For each: capture the failing stage, the diagnostic command, the root cause, and the fix.

---

## Troubleshooting cookbook

These are real issues you will hit; here is the cause and fix.

| Symptom | Cause | Fix |
|---|---|---|
| Build fails: `AccessDeniedException: /hc` | Node remote root is wrong / agent connected before you fixed it | Set node **Remote root directory** to `/home/jenkins/agent`, then restart the agent container |
| Agent offline, logs show handshake/secret error | Wrong `JENKINS_AGENT_SECRET` or URL | Re-copy the secret from the node page, update `.env`, `docker compose --profile agent up -d` |
| `Got permission denied ... docker.sock` | Agent user not in the socket's group | Ensure `group_add: ["0"]` in compose, recreate the agent |
| Trivy scans `.venv` and times out/fails | Old config keys | Keep `scan.skip-dirs` and `vulnerability.ignore-unfixed` nested as in `config/trivy.yaml` |
| Trivy image gate fails on base image | Debian base has fixable CVEs | `apt-get upgrade` in `app/Dockerfile` (already added) |
| Pods `CreateContainerConfigError` | Image runs as a named user but K8s `runAsNonRoot` needs numeric UID | Keep `USER 10001:10001` in `app/Dockerfile` |
| New image not used (`IfNotPresent`) | Same tag reused | Always deploy a new commit-SHA tag, or set `imagePullPolicy: Always` |
| Smoke test `exit code 137` | Exec ran into a pod that was terminating during rollout | Retry logic in `vars/smokeTest.groovy` (already added) |
| `docker login docker.io/nileshkatalkar` fails | `docker login` wants a **host**, not a namespace | Log in to `docker.io`; the pipeline derives `REGISTRY_HOST` |
| Docker Hub push times out mid-layer | Network hiccup | Retry; the pipeline retries 3× automatically |
| Jenkins CLI `Handshake error` | WebSocket transport blocked | Add `-http` to the CLI command |
| REST POST returns `403 No valid crumb` | CSRF protection | Fetch `/crumbIssuer/api/json` and send the crumb header |
| GitHub webhook never triggers | GitHub cannot reach `localhost:8080` | Use a tunnel (ngrok/cloudflared) or trigger builds manually |
| `ImagePullBackOff` with private repo | Kubernetes has no pull secret | Make the repo public, or add an `imagePullSecret` |
| PowerShell shows red text but command worked | `docker`/`git` write progress to stderr | Check `$LASTEXITCODE` instead of the red text |

---

## Teardown

```powershell
# stop and remove the lab stack (deletes Jenkins/registry data!)
docker compose -f docker-compose.lab.yml --profile agent down -v

# remove Kubernetes objects
kubectl delete -f k8s/ --ignore-not-found
```

To keep your Jenkins config but stop containers, use `down` **without** `-v`.

---

## Security checklist (before you show this to anyone)

- [ ] `.env` is gitignored and never committed.
- [ ] No passwords/tokens in the Jenkinsfile, README, or commit history.
- [ ] Docker Hub uses a **PAT**, not your account password.
- [ ] Jenkins admin password is rotated if it was ever shared in a chat or screenshot.
- [ ] The lab kubeconfig is deleted from disk after uploading to Jenkins.
- [ ] Controller executors stay `0`; builds run only on the agent.
- [ ] Production deployments require the manual approval stage.

---

## What to try next

- Add a **GitHub webhook** through a tunnel and watch a `git push` trigger a build.
- Turn on **SonarQube**: `docker compose --profile sonar up -d`, install the SonarQube
  Scanner plugin, configure the `SonarQube-Lab` server, then build with `RUN_SONAR=true`.
- Add **Slack/email notifications** in the `post` block.
- Switch to **GitHub Actions** or **Argo CD** and compare the trade-offs.
- Add **Trivy secret scanning** and a `.trivyignore` with documented exceptions.
- Practice **rollback** as a first-class pipeline stage.

You now have the full picture. Type the commands yourself, break things on purpose,
and read the failing stage output — that is where the learning happens.
