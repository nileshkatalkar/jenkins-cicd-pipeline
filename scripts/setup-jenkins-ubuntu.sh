#!/usr/bin/env bash
# Hardened Jenkins LTS setup reference for Ubuntu 24.04/22.04
set -euo pipefail

sudo apt-get update && sudo apt-get upgrade -y
sudo apt-get install -y fontconfig openjdk-17-jre curl gnupg ca-certificates ufw

# Configure UFW firewall (restrict 8080 to your lab CIDR or local reverse proxy)
sudo ufw allow OpenSSH
sudo ufw allow from 192.168.0.0/16 to any port 8080 proto tcp
sudo ufw --force enable

# Install Jenkins LTS (official keyring)
sudo wget -O /usr/share/keyrings/jenkins-keyring.asc \
  https://pkg.jenkins.io/debian-stable/jenkins.io-2023.key
echo "deb [signed-by=/usr/share/keyrings/jenkins-keyring.asc] https://pkg.jenkins.io/debian-stable binary/" | \
  sudo tee /etc/apt/sources.list.d/jenkins.list > /dev/null
sudo apt-get update
sudo apt-get install -y jenkins
sudo systemctl enable --now jenkins

echo "Initial Jenkins admin password:"
sudo cat /var/lib/jenkins/secrets/initialAdminPassword
