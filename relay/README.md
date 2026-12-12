# Self-host internet access

Use a public Linux machine with a DNS name, Python 3.11 or newer, and a TLS certificate trusted by the PC and phone. Both devices make outbound TCP connections to the relay. It matches them using a random ticket and forwards the inner, pinned TLS stream. The relay can observe addresses, traffic volume and timing. Screen images, keystrokes and files stay encrypted between the paired endpoints.

## Run the relay on Ubuntu 24.04

Run these commands from a copy of this repository on the server. Substitute your own DNS name. Its A or AAAA record must reach this machine. Allow inbound TCP 443 for the service and TCP 80 for certificate issuance and renewal. A reverse proxy in front of the service must support raw TCP pass-through.

~~~bash
relay_host=relay.example.net
sudo apt-get update
sudo apt-get install -y python3 certbot openssl
sudo certbot certonly --standalone -d "$relay_host"
sudo install -D -m 0755 relay/relay.py /opt/lex-relay/relay.py
sudo sh -c 'umask 077; test -f /etc/lex-relay.env || printf "LEX_RELAY_SECRET=%s\n" "$(openssl rand -hex 32)" > /etc/lex-relay.env'
sudo tee /etc/systemd/system/lex-relay.service >/dev/null <<EOF
[Unit]
Description=Lex TLS relay
After=network-online.target
Wants=network-online.target

[Service]
DynamicUser=yes
EnvironmentFile=/etc/lex-relay.env
LoadCredential=chain.pem:/etc/letsencrypt/live/$relay_host/fullchain.pem
LoadCredential=key.pem:/etc/letsencrypt/live/$relay_host/privkey.pem
ExecStart=/usr/bin/python3 /opt/lex-relay/relay.py --port 443 --cert %d/chain.pem --key %d/key.pem
AmbientCapabilities=CAP_NET_BIND_SERVICE
CapabilityBoundingSet=CAP_NET_BIND_SERVICE
NoNewPrivileges=yes
Restart=on-failure

[Install]
WantedBy=multi-user.target
EOF
sudo systemctl daemon-reload
sudo systemctl enable --now lex-relay
sudo systemctl status lex-relay --no-pager
sudo install -d /etc/letsencrypt/renewal-hooks/deploy
printf '#!/bin/sh\nsystemctl restart lex-relay\n' | sudo tee /etc/letsencrypt/renewal-hooks/deploy/lex-relay >/dev/null
sudo chmod 0755 /etc/letsencrypt/renewal-hooks/deploy/lex-relay
~~~

The registration secret in `/etc/lex-relay.env` belongs on the PC. Read it as the server owner and copy the value into the companion’s masked registration field. The phone receives its routing ticket from the paired PC. Renewing the certificate or restarting the service ends active relay sessions. Reconnect from the phone to resume.

## Authorize the phone before leaving home

1. Pair locally. On Windows, open **Internet access**, enter the relay hostname and port (for example, `relay.example.net:443`) and the registration secret. Select **Save routes**.
2. For a direct route, enter a public DNS name or IP and port in **Direct address**. Forward that TCP port to **47832** on the PC and allow the Windows companion through the firewall on that port. A reachable IPv6 address also works. Use brackets around a literal IPv6 address with a port. A relay-only configuration works behind carrier-grade NAT.
3. In **Devices**, select the specific phone, enable **Allow internet access**, enable **Send and retrieve files** and **View screen**, and select **Apply permissions**. In **Files**, choose the folder to share. Its top-level regular files become available for retrieval.
4. Connect the phone locally and wait for its status to sync (up to two seconds). Disconnect. The paired computer now offers **Internet**. If a relay is configured, the **⋯** menu on its card also offers **Force relay**.
5. On mobile data, select **Internet**. Lex tries the configured direct address first. If the connection cannot be established, it tries the relay. The active route appears on both devices. **Force relay** skips the direct attempt.

The companion must be running in the signed-in Windows session and the PC must be awake. **Disconnect session** ends all active channels and preserves pairing. **Revoke phone** also removes its key and pending file offers. Restoring access requires local pairing and both approvals.
