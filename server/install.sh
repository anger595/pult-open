#!/bin/bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
[[ $EUID -ne 0 ]] || { echo "Install as the SSH user, without sudo."; exit 1; }
home=$HOME/.local/share/pult
mkdir -p "$home/app" "$HOME/.local/bin" "$HOME/.config/systemd/user"
if [[ ! -e "$home/config.json" ]]; then
    [[ -n ${1:-} ]] || { echo "Pass a private config.json path"; exit 1; }
    install -m 0600 "$1" "$home/config.json"
fi
python3 -B - "$home/config.json" <<'PY'
import sys,json
from urllib.parse import urlsplit
with open(sys.argv[1]) as f:
    cfg=json.load(f)
assert urlsplit(cfg["endpoint"]).scheme=="https"
PY
python3 -Bs -m unittest -q
for mod in core monitor actions projects main; do
    install -m 0600 "$mod.py" "$home/app/$mod.py"
done
install -m 0600 pult.service "$HOME/.config/systemd/user/pult.service"
cat > "$HOME/.local/bin/pult" <<'END'
#!/bin/sh
exec /usr/bin/python3 -EBs "$HOME/.local/share/pult/app/core.py" "$@"
END
chmod 700 "$HOME/.local/bin/pult"
systemctl --user daemon-reload
systemctl --user enable pult.service
systemctl --user restart pult.service
sleep 2
systemctl --user is-active pult.service
if [[ $(loginctl show-user "$USER" -p Linger --value) != yes ]]; then
  echo "To start at boot enable lingering: sudo loginctl enable-linger $USER"
fi
