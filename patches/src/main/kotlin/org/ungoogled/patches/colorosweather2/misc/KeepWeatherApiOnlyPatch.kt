package org.ungoogled.patches.colorosweather2.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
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
 * The real forecast/search host, measured in 17.15.200 code (1.0.33 correction):
 * BuildConfig.hostServer is XOR-encoded and decodes to
 * https://weather-server.allawntech.com — search (/weather/citySearch/v2/sdk),
 * hot cities (/hotcity/v0/sdk) and forecast all go there via the in-APK
 * WeatherServiceHelper/SearchService/HotCityService, NOT via the companion
 * com.coloros.weather.service and NOT to weather.oppomobile.com (that literal
 * exists in dex but is not the API host; 1.0.32 named it wrongly). Because the
 * host is XOR-encoded it never appears as a plain literal, so the allawntech
 * blocklist below cannot redirect it — it stays reachable at runtime, which is
 * what this patch wants. Plain allawntech literals in the APK are the ad/traffic
 * hosts (os-ad-cn, traffic-operation-cn) and ARE redirected. If a future build
 * spells weather-server.allawntech.com plainly, the kept-host exemption in the
 * rewrite below leaves that literal whole.
 * Everything else measured is redirected to invalid.invalid. This is a measured
 * blocklist, not a true domain allowlist: a host built at runtime (string
 * concatenation, server-delivered config, native code) is not in any literal and
 * cannot be redirected here, and Android's networkSecurityConfig cannot block
 * domains either (it governs cleartext/trust/pinning).
 */
private val KEPT_WEATHER_HOSTS = listOf(
    "weather-server.allawntech.com",
)

/**
 * Non-weather hosts measured on 17.15.200, redirected to invalid.invalid so the SDKs fail
 * DNS instead of phoning home with the retained INTERNET permission:
 * - *.amap.com / *.autonavi.com — AMap location/maps (restsdk/wb/m5/mpsapi/yuntuapi/
 *   restapi/lbs/apiinit/apilocate/wap/adiu/dualstack-*, mst01.is.autonavi.com).
 * - *.heytapmobi.com — ads (adx, stg-data), NearX/OMS (oms-forward-cn), feedback
 *   (rest-cn-feedback), instant apps (api-cn.instant).
 * - *.heytapimage.com — ad SDK config/assets (adsfs, adsfs-sdkconfig).
 * - *.allawntech.com plain literals — CN ads/traffic (os-ad-cn, traffic-operation-cn).
 *   The weather host weather-server.allawntech.com is XOR-encoded, never a plain
 *   literal, so this pattern cannot touch it; the kept-host exemption covers a
 *   future plain spelling.
 * - *.wanyol.com — OPPO test hosts (oms-test, i.test.browserproxy).
 * - adsfs/e/cloudi.browser/weather.oppomobile.com — ad assets, event upload,
 *   HeyTap-browser cloud-config host (also manifest meta-data, neutralised
 *   below), and the weather.oppomobile.com literal that is NOT the API host.
 * - weathercn.com / weather.com — attribution/privacy links, not data paths;
 *   only weather-server.allawntech.com stays reachable.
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
        """(adsfs|e|cloudi\.browser|weather)\.oppomobile\.com|e\.heytap\.com|""" +
        """(www\.|m\.)?weathercn\.com|(?<![a-zA-Z0-9-])weather\.com|""" +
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
 * Keep weather API only (weather-server.allawntech.com) — consent switch, default ON.
 *
 * Measured data path (17.15.200): Add-City search, hot cities and forecast run
 * in-APK (WeatherServiceHelper -> SearchService/HotCityService,
 * WeatherInfoBaseDataSource) against https://weather-server.allawntech.com
 * (XOR-encoded BuildConfig.hostServer). Requests carry a hardcoded stock
 * pkgName/appId auth code; no signing-cert check was found in the
 * search/hot-city/forecast path. Attestation + vaid/duId device identifiers
 * attach only to the location (/weather/location/...) and index-ad paths —
 * this patch cuts the location datasource entries so they never fire
 * (manual city only; the "current location" city will not resolve).
 *
 * Language: search/hot-city language comes from LanguageCodeUtils.getLocale()
 * and forecast language from toLanguageTag() — the phone locale (uk-UA for
 * Бос), which the CN server plausibly answers with empty lists instead of an
 * English fallback. Both are forced to en-US here: city names and forecast
 * text come back in English, UI resources are unaffected. If NextDNS blocks
 * weather-server.allawntech.com the lists stay empty regardless — allowlist
 * that exact host.
 *
 * What Бос consents to with it on: IP address, searched/selected city, and
 * request headers (phone model, ROM version, app version) go to
 * weather-server.allawntech.com (OPPO/HeyTap CN). No account, no advertising
 * ID, no fine GPS, no vaid/duId: those permissions/components/paths are cut.
 * Trackers/ads/AMap/HeyTap hosts stay redirected to invalid.invalid.
 *
 * Disable this patch (keep Privacy) and the clone has no INTERNET at all:
 * offline, forecast dead, only cached data if any. Intended off position.
 */
@Suppress("unused")
val keepWeatherApiOnlyPatch = bytecodePatch(
    name = "Keep weather API only (weather-server.allawntech.com)",
    description = "City search and forecast talk only to weather-server.allawntech.com: " +
        "your IP, searched/selected city and phone model/ROM/app version headers go to " +
        "OPPO's CN weather server. Language forced to en-US (uk-UA gets empty lists). " +
        "Location/attestation paths cut, manual city only. Disable it and the clone is " +
        "fully offline (forecast dead). Trackers/ads/account/push stay removed either way.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_WEATHER_CN)
    dependsOn(privacyPatch, manifestWeatherApiPatch)

    execute {
        // Force en-US request language. Measured callers: AddCityViewModel
        // searchCity/updateHotCities pass LanguageCodeUtils.getLocale();
        // WeatherInfoBaseDataSource puts toLanguageTag() as forecast "language".
        // Both are static ()Ljava/lang/String; — return the constant at entry.
        for (methodName in listOf("getLocale", "toLanguageTag")) {
            val method = mutableClassDefByOrNull(
                "Lcom/oplus/weather/utils/LanguageCodeUtils;",
            )?.methods?.firstOrNull {
                it.name == methodName && it.returnType == "Ljava/lang/String;" &&
                    it.parameterTypes.isEmpty()
            } ?: throw PatchException(
                "LanguageCodeUtils.$methodName() not found; language forcing unmeasured on this build",
            )
            method.addInstructions(
                0,
                """
                    const-string v0, "en-US"
                    return-object v0
                """.trimIndent(),
            )
        }
        log.info("Weather API only: request language forced to en-US (getLocale/toLanguageTag)")

        // Cut location/attestation paths (manual city only). vaid (OpenID) is
        // put only in LocationDataSource.addOtherParams; both network entries
        // that reach it are stopped here. getLocationCityInfo is void (seedling
        // destination fetch becomes a no-op). getCityFromNet is a suspend
        // function returning CityResult — return CityResult(null, -1), the same
        // shape its own error path returns, so callers see "no city", not a crash.
        val locationDataSource =
            "Lcom/oplus/weather/service/network/datasource/LocationDataSource;"
        val voidEntry = mutableClassDefByOrNull(locationDataSource)?.methods?.firstOrNull {
            it.name == "getLocationCityInfo" && it.returnType == "V" &&
                it.parameterTypes.joinToString("") == "DDII"
        } ?: throw PatchException("LocationDataSource.getLocationCityInfo(DDII)V not found")
        voidEntry.addInstructions(0, "return-void")
        val suspendEntry = mutableClassDefByOrNull(locationDataSource)?.methods?.firstOrNull {
            it.name == "getCityFromNet" && it.returnType == "Ljava/lang/Object;" &&
                it.parameterTypes.joinToString("") == "DDILjf0;"
        } ?: throw PatchException("LocationDataSource.getCityFromNet(DDILjf0;) not found")
        suspendEntry.addInstructions(
            0,
            """
                new-instance v0, Lcom/oplus/weather/location/network/CityResult;
                const/4 v1, 0x0
                const/4 v2, -0x1
                invoke-direct { v0, v1, v2 }, Lcom/oplus/weather/location/network/CityResult;-><init>(Ljava/lang/Object;I)V
                return-object v0
            """.trimIndent(),
        )
        log.info("Weather API only: location datasource entries cut (no vaid/attestation path)")

        var neutralised = 0
        rewriteStringLiterals { literal ->
            when {
                // A literal naming the kept weather host is left whole, even if
                // it also mentions a blocked host: breaking the forecast
                // endpoint to block a secondary mention is the wrong trade.
                KEPT_WEATHER_HOSTS.any { it in literal } -> null
                BLOCKED_HOST.containsMatchIn(literal) -> {
                    neutralised++
                    BLOCKED_HOST.replace(literal, "invalid.invalid")
                }
                else -> null
            }
        }
        log.info("Weather API only: $neutralised non-weather host literals neutralised")
        // Measured: dozens of blocked-host literals (AMap alone ~40 occurrences).
        // Zero means this is not the audited build and INTERNET retention is untrusted.
        if (neutralised == 0) {
            throw PatchException(
                "no non-weather host literals found; this build's endpoints are unmeasured — " +
                    "audit the exact APK before trusting INTERNET retention",
            )
        }
    }
}
