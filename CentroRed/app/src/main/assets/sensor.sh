#!/system/bin/sh
# CentroRed: detector de ping. Android contesta los pings sin decirselo a las apps, pero ADB
# puede leer cuantos llegaron. Solo lee contadores; se para al reiniciar o al lanzar otro.
P=com.tiosistemas.centrored
F=/data/local/tmp/centrored.sensor
echo $$ > $F
lee() {
  N=0
  while read -r a b c d e f g h i j resto; do
    [ "$a" = "Icmp:" ] && [ "$b" != "InMsgs" ] && N=$j
  done < /proc/net/snmp
  [ -r /proc/net/snmp6 ] && while read -r a b; do
    [ "$a" = "Icmp6InEchos" ] && N=$((N + b))
  done < /proc/net/snmp6
}
manda() {
  cmd activity broadcast -f 0x10000000 -n $P/.Sensor --ei pings $1 --es vecinos "$2" >/dev/null 2>&1
}
lee; antes=$N; toca=0
while true; do
  read -r yo < $F; [ "$yo" = "$$" ] || exit 0
  if [ $SECONDS -ge $toca ]; then
    toca=$((SECONDS + 240))
    cmd package path $P >/dev/null 2>&1 || exit 0
    manda 0 ""
  fi
  lee
  [ $N -gt $antes ] && manda $((N - antes)) "$(ip neigh show | grep lladdr | tr '\n' ';')"
  antes=$N
  sleep 1
done
