#!/bin/sh
set -eu
if ! command -v pw-loopback >/dev/null 2>&1; then
  echo 'Не найден pw-loopback. Установите утилиты PipeWire из репозитория дистрибутива.' >&2
  exit 1
fi
echo 'Выберите CTRL_RA Bus для отправки в канал, CTRL_RA Mic для входа Discord. Ctrl+C завершает сеанс.'
exec pw-loopback --name ctrl_ra_bridge --channels 2 \
  --capture-props='media.class=Audio/Sink node.name=ctrl_ra_bus node.description="CTRL_RA Bus" priority.session=1 node.virtual=true' \
  --playback-props='media.class=Audio/Source node.name=ctrl_ra_mic node.description="CTRL_RA Mic" priority.session=1 node.virtual=true'
