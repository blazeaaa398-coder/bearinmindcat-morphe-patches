# BOS fork audit

## v2.10.81 (2026-12-27) — PNG decoder 1-bit fix (Maps Day/night icon)
Device patching Maps 26.44.06.1006895251 with BOS 1.0.73 failed:
Day/night app icon PatchException "unsupported PNG: bit depth 1,
interlace 0" at Png.decode (GlassBottomBarPatch). Shared decoder only
accepted 8-bit. Fix: decode 1/2/4-bit greyscale and palette plus
16-bit all types, samples unpacked MSB-first, scaled to 8-bit,
filter distance at least 1 byte, tRNS honoured unscaled, palette
index bounds-checked. Icon output still written as 8-bit RGBA.
No other behaviour change vs v2.10.80.
No new hosts, permissions, trackers or data collection.
Not device-tested.

## v2.10.74 (2026-12-27) — Maps glass inner surface + night icon baked legacy
Device verdict on BOS 1.0.69: nothing changed - Parks/Restaurants/
Groceries, layers, location and directions still opaque; night icon
still a gradient square with black gaps at sides/top/bottom; day icon
fine, search/bottom capsule right. Dump maps-glass-dump_12_whjh.txt
proof: composeViews=0 (real Views, not Compose); location matched
container mylocation_button 201x192 but the opaque white square is
inner fab_icon 144x144 (72%/75%) - old code painted the container and
only cleared inner ViewGroups filling >=90%; layers anchor
location_fab_tutorial_anchor is a plain View at button bounds - inner
clearing only touched ViewGroups; chip/FAB tints were cleared with
null, which resets several to opaque theme defaults. Fix: paint the
largest inner surface with its own background (50-100% of target),
clear target + every large descendant background/tint (any View),
transparent tint state lists never null, chip/side target accepted
without background/clickable flags, fab_icon id detection, chips/
layers/location/directions alpha a little denser than bottom capsule
and more translucent than search, diagnostic dump now includes
top/right hierarchy with background class/clickable/ours flag.
Search and bottom capsule untouched. Night icon: YouTube-proven
method (approved 1.0.67) - baked night legacy PNG per density
(Brave gradient + original pin to every edge, gradient through pin
centre), night adaptive also in anydpi without -v26, stock background
resource night-overridden with the gradient; adaptive gradient
background + original pin foreground kept. Day icon untouched.
No new hosts, permissions, trackers or data collection.
Not device-tested.

## v2.10.73 (2026-12-27) — Maps chips/side buttons glass, night icon Brave method

Device verdict on BOS 1.0.68: search glass right; Parks/Restaurants/
Groceries chips and location/directions buttons opaque; night pin
much smaller. Chip detection required 28dp label height (chip label
~20dp) so chips never matched; fixed detection/climb, Chip/
MaterialButton/tint clearing, same-size parent backing cleared,
right-edge geometry fallback for layers/location/directions, alpha
just denser than bottom capsule, directions teal toned. Search and
bottom capsule untouched. Night icon: adaptive mipmap-night-anydpi-v26
in decoded res tree, gradient background, stock pin foreground verbatim
original scale white-to-transparent, no monochrome, no legacy/bitmap
PNG (padded square + shrunken pin in 1.0.64-1.0.68). No new hosts,
permissions, trackers or data collection. Not device-tested.

## v2.10.48 (2026-12-24) — ColorOS Calendar telemetry hand-off fix
Device run of bundle 1.0.30 failed in `Remove trackers and network access`:
`OplusTrack's ProxyRecorder.addTrackEvent not found`. Dex inspection of stock
Calendar 17.9.0 shows this build bundles the newer DRS OplusTrack
(com.oplus.drs.statistics.*); the older com.oplus.statistics.record.ProxyRecorder
the launcher ports cut does not exist here. Privacy patch now cuts the measured
binder hand-offs instead: DRS SimplerRouter.addTrackEvent (funnel for all DRS
agents) and ContentProviderRecorder.addTrackEvent (statistics provider),
Seedling StatisticsTrackUtil uploadBusinessTrack/uploadTechTrack (pantanal ums
provider), and all 5 call sites of framework NearMeStatistics.onBaseEvent
(nop; exact count asserted). Manifest <queries> telemetry provider authorities
(statistics/support/DCC/DRS/htms, 8 occurrences) and htms/pantanal.ums/utrace
package visibility removed; OCar authority kept. NearX track uploads over
OkHttp and dies with INTERNET removal. No new network/permissions/trackers;
patch code only removes things from the target app.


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

- Privacy defaults pass 2 (v2.10.6, 2026-12-17): Samsung Keyboard
  `Always incognito`, `No contacts access`, `Hide Galaxy AI`,
  `Hide Translate`, `Hide Samsung Pass`, Waze `No AI reporting` and
  `No Google Assistant`, and Samsung Gallery `Remove Google services`
  are default on (privacy protections, local only). Waze
  `Share alerts with Maps` stays opt-in as a patch and its in-app
  switch now also starts off; the alerts broadcast is
  package-restricted to the stock/Ungoogled/microG Maps packages, so
  no other app can listen (a Maps renamed to a custom package name
  will not receive alerts). Samsung Keyboard
  `Remove internet permission` deliberately stays opt-in: turning it
  on by default would break GIFs, stickers, translation, AI tools
  and language downloads. Already-patched apps keep their saved
  in-app switch states until re-patched / data cleared.

- ColorOS Calendar (v2.10.46, 2026-12-24): new patch set for stock
  `com.coloros.calendar` 17.9.0 only (audited build 17009000). Three
  default-on patches, patch code only, applied locally in Morphe Manager;
  no modified OPPO APK is produced or redistributed.
  `Change package name` clones it beside stock as
  `org.ungoogled.coloroscalendar` (package, all provider authorities,
  declared permissions and code literals move; stock untouched).
  `Remove trackers and network access` removes INTERNET/cleartext,
  location/mic/contacts/all-packages/media and OPPO/HeyTap vendor
  permissions, disables NearX/DCC/HeyTap push/cloud/log/AMap/ads
  components and the subscription authenticator/sync adapter, and cuts
  OplusTrack's binder hand-off. Weather, subscription downloads, HeyTap
  cloud/push, AMap, Breeno cards and CalDAV/Feishu/DingTalk logins die
  by design; Google calendars keep working via the system
  CalendarProvider. `No hieroglyphs, hide lunar UI` overwrites Chinese
  default strings with the stock ru (option en) translations — stock has
  no Ukrainian resources — blanks Han string-array entries and hides
  lunar/almanac/horoscope layout views; the month-cell lunar sub-label
  is code-drawn and may remain until first device test. Runtime is
  unproven: first launch on device decides. Rollback: uninstall the
  clone; stock was never touched.

- ColorOS Calendar fix (v2.10.47, 2026-12-24): first device patch run
  (Morphe Manager 2.12.0) failed in `Change package name` with "package
  rename found only 37 authorities". Root cause was the assertion, not
  the rename: the manifest has 37 application providers (37 authority
  entries, 36 unique — CloudAcrossProcDataProvider is declared twice)
  plus 5 `<provider>` visibility declarations inside `<queries>` naming
  other apps' authorities, which must not be renamed; the audit had
  counted all 42 provider elements. Assertion now expects the measured
  37 entries / 36 unique / 2 declared permissions exactly. Same audit
  pass found the next failure before it shipped: default strings are
  mostly English, only 416 contain Han and none has a ru counterpart,
  so `No hieroglyphs` would have replaced 0 and tripped its `<500`
  assertion after blanking them; it now asserts replaced+blanked >= 300,
  and the en option reads the default English strings as its source
  (values-en holds only 4 strings). No other behavior change. Runtime
  still unproven; rollback: uninstall the clone.

## v2.10.64 (2026-12-25) — upstream v2.10.7 merge, ColorOS clones removed
Merged bearinmindcat v2.10.7: dual microG-RE package support
(`app.revanced.android.gms` + `app.morphe.android.gms`) for Gmail, Maps,
Photos and Translate; Gmail extra-compact list is now a Settings toggle
(patch included by default, switch off by default, no visual change);
Maps hide-reviews (runtime switch off by default); Maps 120 Hz
navigation fix; power-saving black bars fix.
BOS changes on top: Maps WhatsApp button is opt-in — patch default off
and in-app switch default off, so the approved Maps look and package
visibility are unchanged unless explicitly enabled. All BOS ColorOS CN
clone patches (Calendar, Notes, Clock, Calculator, Recorder, Gallery,
File Manager, Weather, Documents; `org.ungoogled.coloros*` clone
packages) and their shared helpers (BosDiagnostics/BosIcons/
OriginalIcons) are removed from this fork; stock ColorOS apps are used
as-is. Gmail/Maps glass capsule patches untouched by the merge.
Not device-tested; candidate-first via BOS bundle 1.0.42-candidate1.

## v2.10.67 (2026-12-27) — Maps night icon gradient like Brave/Phone
Bos: dark Maps icon with exactly the Brave gradient, not flat black.
Day/night app icon patch: night background drawable and the night
override of the stock background resource are now the Brave/Phone
linear gradient (#383838 top -> #262626 centre -> #141414 bottom,
angle 270, centreY 0.5), same stops as BOS Brave 1.0.57/1.0.59.
Original pin foreground/inset/monochrome copied verbatim; baked white
square and white pin centre are faded transparent by the existing
code, so the gradient shows through them by height. Day icon, Maps
bar/capsule and WhatsApp opt-in untouched. No new hosts, permissions,
trackers or data collection. Not device-tested; ColorOS launcher
night-icon pickup can only be checked on the device.
## v2.10.68 (2026-12-27) — Maps glass controls, denser than the bar
Bos: top/side buttons transparent but a little denser than the
bottom bar so they stay readable. GlassBar.styleGlassControls:
search bar, Restaurants/Coffee/Groceries chips, layers/compass and
directions FAB matched by id/text/description with strict size and
position guards; background replaced with a translucent gradient at
alpha 230/222 (capsule is 205/195), directions keeps green tint.
Background only - text, icons, layout and clicks untouched; no view
alpha. Compose surfaces without a real View do not match (graceful
no-op), so device test decides how much of it lands. Idempotent via
OUR_BG. No network/permissions/trackers. Not device-tested.

## v2.10.69 (2026-12-27) — Maps icon full-bleed HQ + glass controls alpha-only
Device verdict on 1.0.64: night icon gradient was an inner square with
a black frame and a blurry pin; search became a dark drawn bar with an
oval inside, chips sat on a dark tray, side/directions buttons stayed
opaque. Icon: full-bleed per-density PNG gradient background and
foreground (108-432), largest stock pin supersampled 2x, near-white
soft-blended into the gradient by canvas height, pin at original
inset scale, no foreground inset, day untouched. Glass controls:
original shape/colours preserved, only own-background alpha lowered
(212, directions 205; capsule ~195), outermost nested surface only,
chip climb limited to chip-sized parents, mylocation button included,
no-background surfaces stay stock, same day/night. No new hosts,
permissions, trackers or data collection. Not device-tested.


## v2.10.70 (BOS 1.0.66) — Maps icon/search/location/directions matte glass, night nav centre
Device verdict on 1.0.65 (screenshots + dumps day/night): night icon still a gradient square inside a black frame; wide search pill opaque; location/compass and green directions opaque; night navigation capsule shifted right (dump: footer [132,2120,1212,2354], bottom_nav [264,2126,1080,2312] vs day [0..1080]/[132..948]).
- Icon: transparent HQ pin foreground (near-white fades out) over Brave/Phone gradient background shape no same-name PNG conflict, no monochrome night layer, legacy night icon PNG gradient-filled to the edges. Day untouched.
- Search pill, location/compass button, directions button: same matte-glass design as bottom capsule, a little denser (alpha 218/208 day, 224/214 night vs capsule 195/185, 205/195), directions keeps teal tint. MaterialCardView/FAB tint cleared by reflection so translucency actually shows. Chips/layers unchanged alpha-only. True backdrop blur has no platform API inside another app's view tree; matte look is translucent gradient + hairline stroke, honestly not blur.
- Night nav: stale translationX/Y cleared on bar and full-width parents, parent left/right margins cleared, capsule centres as in day.
No new hosts, permissions, trackers or data collection. Not device-tested.

## v2.10.71 (BOS 1.0.68) — Maps glass controls: no outline/backing, whole surfaces
Device verdict on BOS 1.0.67: YouTube night icon approved; Maps glass
controls rejected - a glass outline/backing tray was drawn around the
search bar and buttons, inner pill stayed opaque. Fix: search target
stops at the first wide surface itself (never climbs to the taller
container), chips (Parks/Restaurants/Groceries) and location/directions
buttons target only themselves, control gradient has no stroke,
MaterialCardView stroke/elevation and FAB elevation cleared, filling
inner container backgrounds cleared so the surface is one whole
translucent pill a little denser than the bottom capsule (alpha
218/208 day, 224/214 night), day and night. Bottom capsule untouched.
Maps night icon unchanged from 1.0.67. No new hosts, permissions,
trackers or data collection. Not device-tested.

## v2.10.72 (BOS 1.0.68) — Maps night icon single-layer
Device verdicts 1.0.64-1.0.67: inner gradient square with black frame
unchanged through opaque-foreground and transparent-pin-over-gradient
adaptive designs; adaptive path is dead on ColorOS launcher for Maps.
Night icon fully replaced: single-layer HQ PNG (gradient+pin baked to
every edge, pin centre gradient, supersampling 4x) referenced as a
bitmap drawable in night anydpi, legacy night PNGs same image. No
adaptive layers to shrink, no monochrome. Day untouched. Glass
controls fix from v2.10.71 included. Not device-tested; if the square
still shows after re-patch, it is launcher icon cache (clear launcher
data / re-add icon).

## BOS v2.10.75 — Maps search/chips dump16 fix, night icon resourceFile (2026-12-27)
- Dump16 proof: search inner GradientDrawable ours=true but invisible (transparent backgroundTintList tinted own gradient); chips stock RippleDrawable ours=false (background replacement undone by rebind); CardView [18,117,1062,315] is search surface; chips material Chip desc Search for Parks/Restaurants/Groceries; GmmComposeView full-screen, no directions/layers View (Compose limit), anchor/fab_icon tutorial placeholders.
- Fix: tint reset null before own background; search CardView cardBackgroundColor translucent (1.0.68 approved), inner cleared; chips chipBackgroundColor translucent re-checked every pass; chip detection desc search for + height 64dp.
- Night icon: resourceFile for all night resources (Brave/YouTube-proven); plain decoded-tree File writes were not compiled in, square on black plate 1.0.64-1.0.70. Foreground bos_maps_pin_night no inset, legacy baked gradient+pin, background gradient, stock bg night override. Day untouched.
- No new hosts/permissions/trackers. Not device-tested.
