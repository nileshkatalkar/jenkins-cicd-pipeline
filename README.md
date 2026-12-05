# Project 3 — Jenkins Enterprise-Style CI/CD Pipeline

![Jenkins Enterprise CI/CD Architecture](images/architecture.jpg)

## Objective
Design and operate an enterprise-style **Jenkins** CI/CD pipeline on Ubuntu Linux that checks out code from GitHub via webhooks, runs unit tests, executes **SonarQube** static analysis and **Trivy** container/filesystem security scans, builds and pushes an immutably tagged Docker image, deploys to **Kubernetes**, runs a smoke test, and practices structured failure-injection drills.

---

## Skills Covered
- Ubuntu Linux Administration (`ufw`, SSH hardening, `systemctl`, `journalctl`, `ss`, disk/memory triage)
- Jenkins LTS Controller + Dedicated Build Agents (Labels, Executors, RBAC, Credential Binding)
- GitHub Webhooks & Multibranch / Pipeline-from-SCM Jobs
- Declarative `Jenkinsfile` + Reusable Shared Libraries (`vars/*.groovy`)
- Automated Testing (`pytest`), Code Quality (SonarQube Quality Gate) & Security Scanning (Trivy)
- Kubernetes Rollouts, Smoke Testing, Safe Replay & Rollback

> **New to this project?** Follow the hands-on
> [`docs/from-scratch-walkthrough.md`](./docs/from-scratch-walkthrough.md) — it rebuilds
> everything step by step on Windows + Docker Desktop, with checkpoints and troubleshooting.

---

## Target Architecture

```text
Developer ─► GitHub (Webhook) ─► Jenkins Controller ─► Labeled Linux Agent
   ├─ 1. Checkout & Record GIT_COMMIT
   ├─ 2. Unit Tests (pytest)
   ├─ 3. Quality Gate (SonarQube)
   ├─ 4. Security Scan (Trivy FS + Image)
   ├─ 5. Docker Build (immutable COMMIT_SHA tag)
   ├─ 6. Registry Push (Jenkins Credentials)
   ├─ 7. Kubernetes Deploy + Rollout Wait
   └─ 8. HTTP Smoke Test & Notification
```

---

## Prerequisites
- Ubuntu 24.04/22.04 VM or Linux host
- Supported Java LTS (Java 17 or 21) + Jenkins LTS
- Git, Docker Engine, `kubectl`, and a local `kind` / `minikube` (or cloud) Kubernetes cluster
- Optional: SonarQube container + `trivy` CLI

---

## Step-by-Step Practice Guide

### Phase 1 — Prepare Ubuntu & Install Jenkins Safely

1. Review and execute [`scripts/setup-jenkins-ubuntu.sh`](./scripts/setup-jenkins-ubuntu.sh) on a disposable Ubuntu VM:
   - Updates packages, configures `ufw` (SSH restricted + port `8080` private/reverse-proxied)
   - Installs OpenJDK 17, Jenkins LTS, Docker Engine, `kubectl`, and `trivy`
2. Verify Jenkins service and diagnostic logs:
   ```bash
   sudo systemctl status jenkins
   sudo journalctl -u jenkins -n 100 --no-pager
   ss -lntp | grep 8080
   ```
3. **Hardening**:
   - Disable anonymous read access under **Manage Jenkins → Security**
   - Install **Role-based Authorization Strategy** and **Credentials Binding** plugins only (keep plugin footprint minimal)
   - Configure a dedicated Linux **Build Agent** with label `linux-docker` and set controller executors to `0` so untrusted builds never run on the controller.

---

### Phase 2 — Configure Credentials, Shared Library & Webhook

1. Add credentials in **Manage Jenkins → Credentials**:
   - `dockerhub-creds` (Username/Password or Personal Access Token for Docker Hub) — used by the default `docker.io/nileshkatalkar` registry
   - `registry-creds` (optional Username/Password for a local/private registry such as `127.0.0.1:5001` or GHCR)
   - `kubeconfig-lab` (Secret file for target cluster)
   - `github-webhook-secret` (Secret text)
2. Register the local [`vars/`](./vars/) in **Manage Jenkins → System → Global Trusted Pipeline Libraries** as `devops-shared-lib`.
3. Create a **Multibranch Pipeline** or **Pipeline from SCM** job pointing to the repo-root `Jenkinsfile`.
4. Configure a GitHub Webhook (`https://YOUR_PROXY/github-webhook/`) with the webhook secret.

---

### Phase 3 — Run the 8-Stage Pipeline

1. Ensure the target Kubernetes cluster is running (`kind create cluster --name jenkins-lab` or minikube) and deploy initial manifests:
   ```bash
   kubectl apply -f k8s/
   ```
   The manifest bootstraps `docker.io/nileshkatalkar/jenkins-demo-app:latest`; each pipeline run then replaces it with an immutable commit-SHA tag. To use a different account, change the `REGISTRY` parameter and the manifest image accordingly.
2. Push a commit to trigger the pipeline or run **Build with Parameters** (`TARGET_ENV=staging`).
3. Verify each stage:
   - `pytest` runs unit tests cleanly
   - Trivy scans filesystem and built image for `HIGH,CRITICAL` CVEs
   - Image is tagged with `${GIT_COMMIT.take(7)}` (never `latest` only)
   - `kubectl rollout status` passes and `smokeTest` confirms HTTP `200` on `/health`
   - Production deploys require branch `main` + manual `input` approval.

---

### Phase 4 — Failure-Injection Lab (Mandatory)

Complete all 6 controlled failure drills documented in [`docs/failure-injection-lab.md`](./docs/failure-injection-lab.md):
1. Broken GitHub webhook URL/secret
2. Nonexistent Dockerfile path
3. Missing Jenkins credential ID (confirm zero secret leakage)
4. Invalid image tag (`ImagePullBackOff`)
5. Broken `/ready` endpoint causing `rollout status` timeout
6. Rollback to previous known-good image (`kubectl rollout undo`)

---

## Acceptance Criteria Checklist
- [ ] Git push triggers Jenkins automatically via webhook.
- [ ] Failing unit tests or High/Critical CVEs fail the pipeline early.
- [ ] Docker image is scanned, tagged with commit SHA, and pushed using Jenkins Credentials without printing secrets.
- [ ] Kubernetes rollout + HTTP smoke test pass automatically.
- [ ] At least 3–5 failure scenarios are reproduced, diagnosed, and rolled back cleanly.
