#!/bin/sh
# 經 ume-jump 開隧道後跑 oscar_sync.py（階段：stores|merchants|members|all）。令牌只在進程內，不打印。
# 運營身份二選一：
#   OPS_TOKEN_FILE=<檔案>（運營端網頁登入後的令牌，chmod 600）——優先；
#   否則用自動化私鑰 ~/work/env/ume/automation-ume-ed25519.pem（公鑰要已配在 81）。
S=$(cd "$(dirname "$0")" && pwd)
KEY=$HOME/work/env/ume/automation-ume-ed25519.pem
if [ -n "$OPS_TOKEN_FILE" ]; then
  [ -f "$OPS_TOKEN_FILE" ] || { echo "缺令牌檔 $OPS_TOKEN_FILE"; exit 2; }
else
  [ -f "$KEY" ] || { echo "缺私鑰 $KEY，或設 OPS_TOKEN_FILE"; exit 2; }
fi
ssh -F ~/work/env/ume/ssh.config -o LogLevel=ERROR -o ExitOnForwardFailure=yes -N \
  -L 28081:192.168.3.81:18190 -L 28093:192.168.3.166:18083 ume-jump & T=$!
trap 'kill $T 2>/dev/null' EXIT
sleep 3
AUTOMATION_KEY=$KEY OPS_TOKEN_FILE=$OPS_TOKEN_FILE ${PY:-python3} -I "$S/oscar_sync.py" "$@"
echo rc=$?
