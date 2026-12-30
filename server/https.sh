#!/bin/bash
# Run as root once. Reuse an existing, renewed certificate without copying its key.
set -euo pipefail
[[ $EUID = 0 && $# = 2 ]] || { echo "sudo bash https.sh HOST /etc/letsencrypt/live/NAME"; exit 2; }
host=$1
cert=$2
[[ $host =~ ^[a-zA-Z0-9.-]+$ && $cert =~ ^/etc/letsencrypt/live/[a-zA-Z0-9._-]+$ ]]
[[ -f $cert/fullchain.pem && -f $cert/privkey.pem ]]
if [[ $host =~ ^[0-9.]+$ ]]; then
    openssl verify -verify_ip "$host" -untrusted "$cert/chain.pem" "$cert/cert.pem"
else
    openssl verify -verify_hostname "$host" -untrusted "$cert/chain.pem" "$cert/cert.pem"
fi
target=/etc/nginx/conf.d/pult-6443.conf
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
cat > "$tmp" <<EOF
limit_req_zone \$binary_remote_addr zone=pult_api:1m rate=4r/s;
limit_conn_zone \$binary_remote_addr zone=pult_ip:1m;
server {
    listen 6443 ssl;
    server_name $host;
    ssl_certificate $cert/fullchain.pem;
    ssl_certificate_key $cert/privkey.pem;
    ssl_protocols TLSv1.2 TLSv1.3;
    server_tokens off;
    client_max_body_size 48k;
    client_body_buffer_size 48k;
    client_body_timeout 12s;
    access_log off;
    error_log /dev/null crit;
    location ^~ /v1/ {
        limit_req zone=pult_api burst=12 nodelay;
        limit_req_status 429;
        limit_conn pult_ip 8;
        proxy_set_header Host localhost;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header Connection close;
        proxy_pass http://127.0.0.1:18627;
        proxy_read_timeout 30s;
    }
    location / { return 404; }
}
EOF
if [[ -f $target ]]; then
    cmp -s "$tmp" "$target" || { echo "Existing configuration differs. Aborting."; exit 1; }
else
    if ss -Hln 'sport = :6443' | grep -q .; then echo 'Port already in use'; exit 1; fi
    install -m 0644 "$tmp" "$target"
    if ! nginx -t; then rm -f "$target"; exit 1; fi
fi
nginx -t && systemctl reload nginx
if command -v ufw >/dev/null && LC_ALL=C ufw status | grep -q 'Status: active'; then
    ufw allow 6443/tcp comment 'Pult HTTPS'
fi
echo 'Pult HTTPS 6443 OK'
