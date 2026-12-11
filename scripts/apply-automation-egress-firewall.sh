#!/usr/bin/env bash
set -euo pipefail

# Linux Docker host policy for the production Compose overlay's fixed network.
# The browser worker may reach only the authenticated fixed-purpose model proxy on
# 172.29.240.31:3200. It cannot reach Ollama directly or any other private service.
# The proxy itself owns the fixed Ollama upstream URL and validates a bearer token.
# All other private/reserved destinations are denied; public internet remains available.
# Run after Docker Engine starts and before exposing the production Compose stack.

if [[ "$(id -u)" -ne 0 ]]; then
  echo "Run as root (for example: sudo $0)" >&2
  exit 1
fi
if ! iptables -nL DOCKER-USER >/dev/null 2>&1; then
  echo "DOCKER-USER chain not found. Start Docker Engine with its iptables firewall enabled first." >&2
  exit 1
fi

CHAIN="JOBOS_AUTOMATION_EGRESS"
iptables -N "$CHAIN" 2>/dev/null || true
iptables -F "$CHAIN"

# Permit responses to backend-initiated requests, never new browser-initiated private connections.
iptables -A "$CHAIN" -s 172.29.240.10 -m conntrack --ctstate ESTABLISHED,RELATED -j RETURN

# The only private service exception: authenticated model proxy (never Ollama itself).
iptables -A "$CHAIN" -s 172.29.240.10 -d 172.29.240.31 -p tcp --dport 3200 -j ACCEPT

# Block loopback, private, link-local, metadata, shared, documentation,
# benchmarking, multicast and reserved IPv4 ranges (including DNS-rebinding targets).
for cidr in \
  0.0.0.0/8 \
  10.0.0.0/8 \
  100.64.0.0/10 \
  127.0.0.0/8 \
  169.254.0.0/16 \
  172.16.0.0/12 \
  192.0.0.0/24 \
  192.0.2.0/24 \
  192.168.0.0/16 \
  198.18.0.0/15 \
  198.51.100.0/24 \
  203.0.113.0/24 \
  224.0.0.0/4 \
  240.0.0.0/4; do
  iptables -A "$CHAIN" -s 172.29.240.10 -d "$cidr" -j DROP
done

iptables -A "$CHAIN" -s 172.29.240.10 -j RETURN
iptables -C DOCKER-USER -j "$CHAIN" 2>/dev/null || iptables -I DOCKER-USER 1 -j "$CHAIN"
# Forwarding rules do not cover traffic addressed to the Docker host itself.
# Reject browser-container connections to host services, preserving replies.
iptables -C INPUT -s 172.29.240.10 -m conntrack --ctstate NEW -j DROP 2>/dev/null || \
  iptables -I INPUT 1 -s 172.29.240.10 -m conntrack --ctstate NEW -j DROP
echo "Applied JobOS automation egress policy. Verify with: iptables -vnL $CHAIN"
