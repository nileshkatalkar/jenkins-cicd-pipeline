# Project 3 — Failure-Injection Lab

Reproduce each scenario in your lab, capture command outputs/screenshots (secrets redacted), and verify recovery.

| # | Fault Injected | Expected Symptom | Diagnostic Command | Root Cause & Remediation |
|---|----------------|------------------|--------------------|--------------------------|
| 1 | Wrong GitHub webhook URL or secret | Push succeeds in GitHub, no Jenkins build starts | Check GitHub Webhook **Recent Deliveries** + `/var/log/jenkins/jenkins.log` | 401/404 response from Jenkins; align endpoint `/github-webhook/` and shared secret |
| 2 | Nonexistent `Dockerfile` path in stage | `Build Image` stage fails immediately | Inspect Jenkins stage log | `docker build` cannot stat Dockerfile; fix `dir(...)` or `-f` path |
| 3 | Delete `registry-creds` from Jenkins | `Publish Image` fails cleanly without leaking secrets | Inspect console output | Credential ID missing; restore credential in Jenkins Credentials store |
| 4 | Deploy nonexistent image tag (`:broken999`) | `Deploy to Kubernetes` times out on `rollout status` | `kubectl describe pod -l app=jenkins-demo-app` | `ImagePullBackOff`; fix tag or run `kubectl rollout undo deployment/jenkins-demo-app` |
| 5 | Break `/ready` endpoint to return HTTP 500 | Pod stays `0/1 Ready`, `rollout status` times out at 120s | `kubectl logs` + `kubectl describe pod` | Readiness probe fails; rollback with `kubectl rollout undo` and verify `/health` passes |
| 6 | Build agent offline / Docker socket permission denied | Build queued indefinitely or `Got permission denied while trying to connect to Docker daemon` | `systemctl status docker`, `id jenkins-agent` | Add agent user to `docker` group cleanly (`sudo usermod -aG docker`), restart agent session |
