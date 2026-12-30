#!/bin/bash
set -euo pipefail
[[ $EUID -ne 0 ]] || { echo "Run without sudo"; exit 1; }
systemctl --user disable --now pult.service
rm -f -- "$HOME/.config/systemd/user/pult.service" "$HOME/.local/bin/pult"
systemctl --user daemon-reload
base="$HOME/.local/share/pult"
if [[ ${1:-} = --purge ]]; then
    [[ -n $HOME && $HOME != / && -d $base && ! -L $base && $(realpath -- "$base") = "$HOME/.local/share/pult" ]]
    rm -rf -- "$base"
    echo "Removed Pult including data and keys."
else
    echo "Pult disabled. Data remains in ~/.local/share/pult."
fi
echo "Remove the dedicated HTTPS listener as documented."
