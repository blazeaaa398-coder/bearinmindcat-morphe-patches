package org.ungoogled.patches.colorosweather2.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.colorosweather2.ColorOsWeatherCnConstants.COMPATIBILITY_COLOROS_WEATHER_CN
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File

private val log = java.util.logging.Logger.getLogger("ColorOSWeatherCN")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * Weather hosts measured in the 17.15.200 dex strings / resources — the only hosts this
 * patch leaves reachable:
 * - weather.oppomobile.com (1 dex literal) — the presumed forecast API host. "Presumed":
 *   a host literal proves presence, not role, and the forecast may instead be read from
 *   the companion com.coloros.weather.service provider (12 authority string occurrences)
 *   or built dynamically / signed natively (libcomm-sign-lib.so, libprivate-constants).
 *   The OnePlus build's weather-server.allawnos.com does NOT occur in this APK.
 * - www.weathercn.com / m.weathercn.com — China Weather Network; in resources they are
 *   privacy/about links (m.weathercn.com/privacy.do), possibly also a data source. Kept.
 * - weather.com (1 literal) — likely attribution/link. Kept, flagged unverified.
 * Everything else measured is redirected to invalid.invalid (below). This is a measured
 * blocklist, not a true domain allowlist: a host built at runtime (string concatenation,
 * server-delivered config, native code) is not in any literal and cannot be redirected
 * here, and Android's networkSecurityConfig cannot block domains either (it governs
 * cleartext/trust/pinning). A real allowlist needs an extension OkHttp interceptor.
 * Request signing / API-key binding remains unknown: if the CN API binds requests to
 * package name, signing-cert hash or an appKey issued to com.coloros.weather2, the clone
 * gets auth errors and a dead forecast; there is no honest patch-side fix for that
 * (spoofing OPPO's cert is impossible). First device test decides.
 */
private val KEPT_WEATHER_HOSTS = listOf(
    "weather.oppomobile.com",
    "www.weathercn.com",
    "m.weathercn.com",
    "weather.com",
)

/**
 * Non-weather hosts measured on 17.15.200, redirected to invalid.invalid so the SDKs fail
 * DNS instead of phoning home with the retained INTERNET permission:
 * - *.amap.com / *.autonavi.com — AMap location/maps (restsdk/wb/m5/mpsapi/yuntuapi/
 *   restapi/lbs/apiinit/apilocate/wap/adiu/dualstack-*, mst01.is.autonavi.com).
 * - *.heytapmobi.com — ads (adx, stg-data), NearX/OMS (oms-forward-cn), feedback
 *   (rest-cn-feedback), instant apps (api-cn.instant).
 * - *.heytapimage.com — ad SDK config/assets (adsfs, adsfs-sdkconfig).
 * - *.allawntech.com — CN ads/traffic (os-ad-cn, traffic-operation-cn). Note: allawntech,
 *   not the OnePlus build's allawnos weather host, which is absent here.
 * - *.wanyol.com — OPPO test hosts (oms-test, i.test.browserproxy).
 * - adsfs.oppomobile.com, e.oppomobile.com, cloudi.browser.oppomobile.com — ad assets,
 *   event upload, and the HeyTap-browser cloud-config host (also a manifest meta-data,
 *   neutralised in the manifest half below). weather.oppomobile.com is NOT matched:
 *   these are exact hosts, not the oppomobile.com suffix.
 * - e.heytap.com — event upload. Other heytap.com subdomains are not measured and not
 *   blocked blind; only the measured exact host is.
 * - open.weixin.qq.com / long.open.weixin.qq.com — WeChat share/auth; dies with this.
 * Deliberately not redirected: schemas.android.com / ns.adobe.com (XML namespaces, inert),
 * beian.miit.gov.cn (regulatory filing link), cloud.google.com / developer.android.com /
 * issuetracker.google.com / youtrack.jetbrains.com (library strings, no app traffic).
 * Umeng/SensorsData/Bugly/Firebase hosts from the prepared draft are absent on this build
 * (no such defined classes, no such hosts) and are not in the pattern.
 */
private val BLOCKED_HOST = Regex(
    """([a-zA-Z0-9-]+\.)*(amap\.com|autonavi\.com|heytapmobi\.com|heytapimage\.com|""" +
        """allawntech\.com|wanyol\.com)|""" +
        """(adsfs|e|cloudi\.browser)\.oppomobile\.com|e\.heytap\.com|""" +
        """(long\.)?open\.weixin\.qq\.com"""
)

private val manifestWeatherApiPatch = resourcePatch(
    description = "Re-adds INTERNET for the weather API only; cleartext off, cloud-config hosts neutralised.",
) {
    execute {
        // Network security config: no cleartext anywhere, measured weather hosts named
        // explicitly. No pin-set: pinning needs the server's SPKI hashes measured from
        // the real endpoint, and inventing pins breaks the forecast on cert rotation.
        // This file does NOT block other domains — see BLOCKED_HOST.
        decode("res/xml")
        val xmlDir = File(this["res"], "xml").apply { mkdirs() }
        val domains = KEPT_WEATHER_HOSTS.joinToString("\n") {
            """        <domain includeSubdomains="false">$it</domain>"""
        }
        File(xmlDir, "bos_weather_network_security.xml").writeText(
            """<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="false">
$domains
    </domain-config>
</network-security-config>
"""
        )

        document("AndroidManifest.xml").use { manifest ->
            val root = manifest.documentElement
            val application = manifest.elements("application").single()
            val present = (manifest.elements("uses-permission") + manifest.elements("uses-permission-sdk-23"))
                .map { it.getAttribute("android:name") }.toSet()
            // Privacy removed both; re-add exactly these two, nothing else network-shaped.
            // ACCESS_NETWORK_STATE only tells the app whether a network exists (refresh
            // gating); it grants no traffic by itself. Coarse location was kept by
            // Privacy, not re-added. Inserted before <application>.
            for (permission in listOf(
                "android.permission.INTERNET",
                "android.permission.ACCESS_NETWORK_STATE",
            )) {
                if (permission !in present) {
                    val element = manifest.createElement("uses-permission")
                    element.setAttribute("android:name", permission)
                    root.insertBefore(element, application)
                }
            }
            val previous = application.getAttribute("android:networkSecurityConfig")
            if (previous.isNotEmpty()) {
                log.warning(
                    "Replacing stock networkSecurityConfig $previous; if it pinned the CN " +
                        "weather host, that pinning is gone (cleartext stays off).",
                )
            }
            application.setAttribute("android:networkSecurityConfig", "@xml/bos_weather_network_security")
            application.setAttribute("android:usesCleartextTraffic", "false")

            // Measured manifest meta-data on the HeyTap browser debug activity:
            // server_config_Host=https://cloudi.browser.oppomobile.com and
            // server_config_test_Host=http://i.test.browserproxy.wanyol.com — cloud-config
            // endpoints, not weather. Dex literal rewriting cannot reach manifest values,
            // so neutralise them here. Exactly 2 expected, loud.
            var neutralisedMeta = 0
            for (meta in manifest.elements("meta-data")) {
                if (meta.getAttribute("android:name") in setOf("server_config_Host", "server_config_test_Host")) {
                    meta.setAttribute("android:value", "https://invalid.invalid")
                    neutralisedMeta++
                }
            }
            if (neutralisedMeta != 2) {
                throw PatchException("expected 2 server_config meta-data hosts, found $neutralisedMeta")
            }
        }
    }
}

/**
 * Keep weather API only (CN servers) — the consent switch for network, default ON.
 *
 * What it does: depends on the Privacy patch (so it can never be enabled without the
 * tracker/ads/push cuts), re-adds INTERNET + ACCESS_NETWORK_STATE only, forces HTTPS
 * (cleartext off + network security config naming the measured weather hosts),
 * neutralises every measured non-weather host literal (AMap, ads, NearX/OMS, feedback,
 * cloud config, WeChat) to invalid.invalid, and neutralises the two cloud-config
 * meta-data hosts in the manifest. The prepared draft's cloud-config loader method cuts
 * (CloudBaseConfig.loadConfig / CloudUiConfig.loadCloudUiConfig, taken from the OnePlus
 * build) are dropped: neither class is evidenced in the CN audit, and an absent channel
 * gets no invented cut — the host redirect is the measured backstop.
 *
 * What Бос is consenting to with it on: the forecast request goes to OPPO's CN weather
 * servers (presumed weather.oppomobile.com, possibly via the stock companion service)
 * with his IP address and the location being forecast — coarse location if he grants it,
 * otherwise the manually chosen city; the server can still approximate city from IP.
 * No account, no advertising ID, no fine GPS: those permissions/components are gone.
 *
 * Disable this patch (keep Privacy) and the clone has no INTERNET at all: offline,
 * forecast dead, only cached data if any. That is the intended off position, not a bug.
 */
@Suppress("unused")
val keepWeatherApiOnlyPatch = bytecodePatch(
    name = "Keep weather API only (CN servers)",
    description = "Forecast talks only to OPPO's weather API: your IP and coarse/manual location go to CN servers. " +
        "Disable it and the clone is fully offline (forecast dead). Trackers/ads/push stay removed either way.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_WEATHER_CN)
    dependsOn(privacyPatch, manifestWeatherApiPatch)

    execute {
        var weatherHostSeen = false
        val neutralised = rewriteStringLiterals { literal ->
            if ("weather.oppomobile.com" in literal) weatherHostSeen = true
            when {
                // A literal naming a kept weather host is left whole, even if it also
                // mentions a blocked host (e.g. a combined config string): breaking the
                // forecast endpoint to block a secondary mention is the wrong trade.
                KEPT_WEATHER_HOSTS.any { it in literal } -> null
                BLOCKED_HOST.containsMatchIn(literal) -> BLOCKED_HOST.replace(literal, "invalid.invalid")
                else -> null
            }
        }
        log.info("Weather API only: $neutralised non-weather host literals neutralised")
        if (!weatherHostSeen) {
            log.warning(
                "weather.oppomobile.com literal not seen in dex const-strings; the forecast " +
                    "endpoint may be built dynamically or served by the companion service — " +
                    "device test decides whether the forecast works at all",
            )
        }
        // Measured: dozens of blocked-host literals (AMap alone ~40 string occurrences).
        // Zero means this is not the audited build and INTERNET retention is untrusted.
        if (neutralised == 0) {
            throw PatchException(
                "no non-weather host literals found; this build's endpoints are unmeasured — " +
                    "audit the exact APK before trusting INTERNET retention",
            )
        }
    }
}
