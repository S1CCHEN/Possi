#!/system/bin/sh
# 设备端自测：把 /data/local/tmp/nya.js 以 multipart 形式 POST 给音源导入服务
# 用法: sh /data/local/tmp/post.sh <port> [filename]
PORT=${1:-8887}
NAME=${2:-nya.js}
B=/data/local/tmp/nya.js

{
  printf -- '--X\r\n'
  printf 'Content-Disposition: form-data; name="file"; filename="%s"\r\n' "$NAME"
  printf 'Content-Type: application/javascript\r\n\r\n'
  cat "$B"
  printf '\r\n--X--\r\n'
} > /data/local/tmp/body.bin

LEN=$(wc -c < /data/local/tmp/body.bin)
echo "body=$LEN"

{
  printf 'POST /upload HTTP/1.1\r\n'
  printf 'Host: 127.0.0.1:%s\r\n' "$PORT"
  printf 'Content-Type: multipart/form-data; boundary=X\r\n'
  printf 'Content-Length: %s\r\n' "$LEN"
  printf 'Connection: close\r\n\r\n'
  cat /data/local/tmp/body.bin
} | nc 127.0.0.1 "$PORT"
