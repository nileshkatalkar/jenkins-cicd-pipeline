# Project 3 — Jenkins Administration & Linux Triage Runbook

## Daily Diagnostic Commands
```bash
sudo systemctl status jenkins
sudo journalctl -u jenkins -n 100 --no-pager
df -h
free -h
ss -lntp
docker ps -a
```

## Backup & Maintenance Rules
- Back up `/var/lib/jenkins` (`config.xml`, `jobs/`, `users/`, `secrets/`) before plugin upgrades.
- Keep `buildDiscarder` active on every pipeline so old workspace/artifact logs do not exhaust `/` disk space.
- Treat **Pipeline Replay** strictly as a temporary debugging aid—commit every permanent fix to `Jenkinsfile` in Git.
