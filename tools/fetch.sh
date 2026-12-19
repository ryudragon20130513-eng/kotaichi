#!/bin/sh
# 元データをダウンロードする（技パッチのあとに使う）
set -e
mkdir -p src && cd src
curl -sSL -o gm.json https://raw.githubusercontent.com/pvpoke/pvpoke/master/src/data/gamemaster/pokemon.json
curl -sSL -o moves.json https://raw.githubusercontent.com/pvpoke/pvpoke/master/src/data/gamemaster/moves.json
for c in 1500 2500 10000; do curl -sSL -o rk$c.json https://raw.githubusercontent.com/pvpoke/pvpoke/master/src/data/rankings/all/overall/rankings-$c.json; done
curl -sSL -o move_names.csv https://raw.githubusercontent.com/PokeAPI/pokeapi/master/data/v2/csv/move_names.csv
curl -sSL -o pm_moves.csv https://raw.githubusercontent.com/PokeAPI/pokeapi/master/data/v2/csv/moves.csv
curl -sSL -o gm_latest.json https://raw.githubusercontent.com/PokeMiners/game_masters/master/latest/latest.json
