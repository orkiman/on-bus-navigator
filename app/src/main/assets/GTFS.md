# Kfar Saba GTFS slice
The `.gtfs` file is gzip-compressed UTF-8 JSON. The neutral extension keeps Android resource packaging from implicitly unpacking it.

Source: [Israel Ministry of Transport static GTFS](https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip), snapshot 2026-12-19. This is not a live feed. See the repository README and `scripts/build_ks_gtfs.py` for scope and reproducibility. No user GPS samples or traces are bundled.
