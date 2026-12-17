# BOS fork audit

Verified in code on 2026-12-17:
- ColorOS apps: `Remove telemetry` is default on. It stops OplusTrack/DCS/DCC/DRS
  statistics reaching OPPO's statistics service on OPPO/OnePlus/realme phones.
- Gmail `Remove telemetry` and Google Maps `Remove telemetry` are default on.
- On an OPPO phone, `Enable non-ColorOS ROM support` is not needed for its own
  sake; it is currently a dependency of the ColorOS telemetry patch, so Morphe
  may pull it in automatically. Do not select extra ColorOS patches blindly.
- Supported ColorOS app versions are mostly 16.x. ColorOS 17 system apps may
  be newer and a patch can fail to apply; use the exact supported APK version.
- A patched launcher with the stock package cannot replace the system launcher
  without root/removing stock. Contacts can install beside stock via package rename.
- Maps telemetry removal does not stop Google Maps itself sending location,
  searches and routes to Google, especially while signed in.
- Privacy defaults (v2.10.5, 2026-12-17): Proxy, OpenStreetMap/BRouter data
  (speed/Flock cameras, Avoid Flock), Waze<->Maps alert sharing, any-media-app
  and follow-playing-media access, patched YouTube Music in Waze, GIPHY,
  Xiaomi Cloud import, Honor Weather Open-Meteo forecasts, Play Services
  signature-check bypass and clone (Change package name) patches are opt-in
  (default off). microG support was already opt-in. Local recent-places
  history recording now also starts off. No features removed. Telemetry/ads
  removal and permission removal stay on.
