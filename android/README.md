# Radio til Android

`Radio.apk` er den færdige app. Kanalerne står i `src/dk/toradio/Stations.java`.

Byg på Ubuntu med `./build.sh` (de nødvendige pakker står øverst i filen).

Signeringsnøglen `sign.jks` ligger med vilje ikke her. Læg den i denne mappe, før du bygger.
Uden den laver `build.sh` en ny nøgle, og så kan den nye app ikke installeres oven på den gamle.
