package com.clony

import java.util.Locale

/**
 * Bundled, reviewed SIM profiles. Carrier ranking and PLMN sources are stored
 * on each entry so updates can be checked without a runtime network request.
 * The MCC/MNC-derived catalog data is attributed in docs/sim-profile-catalog.md.
 */
internal data class SimCarrierProfile(
    val countryIso: String,
    val countryName: String,
    val carrierName: String,
    val operatorCode: String,
    val operatorCodeSourceUrl: String,
    val reviewedOn: String,
    val ranking: CarrierRanking? = null
)

internal data class CarrierRanking(
    val subscriberEvidence: String,
    val asOf: String,
    val sourceUrl: String
)

internal data class SimCountryOption(
    val iso: String,
    val name: String,
    val carrier: SimCarrierProfile?
) {
    val details: String
        get() = carrier?.let { "${it.carrierName} · MCC/MNC ${it.operatorCode}" } ?: "No verified carrier"
}

internal fun simCountryName(iso: String): String =
    if (iso == "xk") "Kosovo" else Locale("", iso.uppercase(Locale.ROOT)).getDisplayCountry(Locale.ENGLISH)

internal object SimProfileDirectory {
    private const val REVIEWED_ON = "2026-11-27"
    private val isoCountryCodes = Locale.getISOCountries()
        .map { it.lowercase(Locale.ROOT) }
        .toSet()
    private const val GLOBAL_RANKING_SOURCE =
        "https://resources.telegeography.com/mobile-monsters-the-worlds-biggest-operators"
    private const val EUROPE_RANKING_SOURCE =
        "https://mcc-mnc.dev/insights/largest-mobile-operator-europe-2026"
    private const val UAE_RANKING_SOURCE =
        "https://ise-prodnr-eu-west-1-data-integration.s3-eu-west-1.amazonaws.com/202603/bed5be39-293a-4ea5-b880-4ed20c2c0279.pdf"
    private const val KDDI_RANKING_SOURCE =
        "https://www.kddi.com/corporate/ir/finance/mobile-subscription?aid=co-ir-0001"

    private fun entry(
        iso: String,
        country: String,
        carrier: String,
        plmn: String,
        evidence: String,
        rankingAsOf: String,
        rankingSource: String,
        countrySlug: String
    ) = SimCarrierProfile(
        countryIso = iso.lowercase(Locale.ROOT),
        countryName = country,
        carrierName = carrier,
        operatorCode = plmn,
        ranking = CarrierRanking(evidence, rankingAsOf, rankingSource),
        operatorCodeSourceUrl = "https://mcc-mnc.dev/country/$countrySlug",
        reviewedOn = REVIEWED_ON
    )

    private val rankedProfiles = listOf(

        entry("au", "Australia",            "Telstra",               "50501",  "19,200,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "australia"),
        entry("sg", "Singapore",           "Singtel",               "52501",  "4,800,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "singapore"),
        entry("ca", "Canada",               "Rogers",                "302720", "11,800,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "canada"),
        entry("eg", "Egypt",                "Vodafone Egypt",        "60201",  "48,500,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "egypt"),
        entry("gb", "United Kingdom",       "EE",                    "23430",  "28,100,000 subscriptions",        "2026-06", EUROPE_RANKING_SOURCE, "united-kingdom"),
        entry("it", "Italy",                "TIM",                   "22201",  "29,400,000 subscriptions",        "2026-06", EUROPE_RANKING_SOURCE, "italy"),
        entry("kr", "South Korea",          "SK Telecom",            "45005",  "31,800,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "south-korea"),
        entry("ph", "Philippines",          "Globe Telecom",         "51502",  "88,200,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "philippines"),
        entry("sa", "Saudi Arabia",         "STC",                   "42001",  "24,600,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "saudi-arabia"),
        entry("za", "South Africa",         "Vodacom",               "65501",  "46,800,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "south-africa"),
        entry("es", "Spain",                "Movistar",              "21407",  "21,300,000 subscriptions",        "2026-06", EUROPE_RANKING_SOURCE, "spain"),
        entry("vn", "Vietnam",              "Viettel",               "45204",  "72,400,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "vietnam"),
        entry("th", "Thailand",             "AIS",                   "52001",  "45,900,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "thailand"),
        entry("ar", "Argentina",            "Claro",                 "722310", "24,100,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "argentina"),
        entry("co", "Colombia",             "Claro",                 "732101", "38,500,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "colombia"),
        entry("pl", "Poland",               "Orange Polska",         "26003",  "17,800,000 subscriptions",        "2026-06", EUROPE_RANKING_SOURCE, "poland"),
        entry("my", "Malaysia",             "CelcomDigi",            "50216",  "20,400,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "malaysia"),
        entry("dz", "Algeria",              "Mobilis",               "60301",  "21,200,000 subscriptions",        "2026-06", GLOBAL_RANKING_SOURCE, "algeria"),
        entry("bd", "Bangladesh", "Grameenphone", "47001", "81,261,017 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "bangladesh"),
        entry("br", "Brazil", "Vivo", "72406", "85,361,324 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "brazil"),
        entry("cn", "China", "China Mobile", "46000", "1,011,046,000 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "china"),
        entry("de", "Germany", "Telekom", "26201", "75.32 million subscriptions", "2026-Q1", EUROPE_RANKING_SOURCE, "germany"),
        entry("et", "Ethiopia", "Ethio Telecom", "63601", "86,910,000 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "ethiopia"),
        entry("fr", "France", "Orange", "20801", "27.5 million subscriptions", "2025-Q2", EUROPE_RANKING_SOURCE, "france"),
        entry("in", "India", "Jio", "405854", "477,823,616 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "india"),
        entry("id", "Indonesia", "Telkomsel", "51010", "153,500,000 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "indonesia"),
        entry("ir", "Iran", "MCI (Hamrah-e-Avval)", "43211", "79,000,000 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "iran"),
        entry("jp", "Japan", "au (KDDI)", "44051", "74,511,000 mobile subscriptions", "2026-09", KDDI_RANKING_SOURCE, "japan"),
        entry("mx", "Mexico", "Telcel", "334020", "84,531,000 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "mexico"),
        entry("ng", "Nigeria", "MTN Nigeria", "62130", "92,208,000 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "nigeria"),
        entry("pk", "Pakistan", "Jazz", "41001", "75,421,212 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "pakistan"),
        entry("ru", "Russia", "MTS", "25001", "83.4 million subscriptions", "2025-Q4", EUROPE_RANKING_SOURCE, "russia"),
        entry("tr", "Turkey", "Turkcell", "28601", "38.3 million subscriptions", "2026-08", EUROPE_RANKING_SOURCE, "turkey"),
        entry("ae", "United Arab Emirates", "Etisalat", "42402", "14.57 million active mobile subscribers; 60.0% subscriber share", "2025-12-31", UAE_RANKING_SOURCE, "united-arab-emirates"),
        entry("us", "United States", "T-Mobile", "310120", "165,541,000 subscriptions", "2026-06", GLOBAL_RANKING_SOURCE, "united-states")

    )

    private val profiles = (rankedProfiles + registryCarrierProfiles).sortedBy(SimCarrierProfile::countryName)
    private val profilesByIso = profiles.associateBy(SimCarrierProfile::countryIso)

    val countries: List<SimCountryOption> = (isoCountryCodes + "xk").map { iso ->
        val carrier = findByIso(iso)
        val name = carrier?.countryName ?: simCountryName(iso)
        SimCountryOption(iso, name, carrier)
    }.sortedBy(SimCountryOption::name)

    val pickerCountries = countries.filter { it.carrier != null }

    fun allProfiles(): List<SimCarrierProfile> = profiles

    fun findByIso(countryIso: String): SimCarrierProfile? {
        val normalized = countryIso.trim().lowercase(Locale.ROOT)
        return profilesByIso[normalized]
    }

    fun isComplete(profile: SimCarrierProfile): Boolean =
        (profile.countryIso == "xk" || profile.countryIso in isoCountryCodes) &&
            profile.countryName.isNotBlank() &&
            profile.carrierName.isNotBlank() &&
            profile.operatorCode.matches(Regex("[0-9]{5,6}")) &&
            (profile.ranking == null || with(profile.ranking) {
                subscriberEvidence.isNotBlank() && asOf.isNotBlank() && sourceUrl.startsWith("https://")
            }) &&
            profile.operatorCodeSourceUrl.startsWith("https://") &&
            profile.reviewedOn.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
}
