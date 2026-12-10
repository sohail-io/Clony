# SIM profile catalog

The offline picker offers 241 countries and territories with verified carrier
profiles, including Kosovo (XK). The catalog's original 35 presets, with their
current carrier, PLMN, subscriber evidence and ranking period, are in
`SimProfileDirectory.kt`. The other 206 entries come from
`RegistryCarrierProfiles.kt` and identify a representative operating network.
A subscriber ranking is optional for these entries.

## Verification and shared networks

The 2026-11-29 review matched each new carrier and full PLMN to an Operational
record in the [MCC-MNC.dev CSV](https://mcc-mnc.dev/data/networks.csv).
Leading zeros are significant. Records marked allocated, testing, withdrawn or
unknown alone do not qualify. The source CSV has SHA-256
`689a104621ac1b9896ffe9ff7d0d77d894b4f9812b32eb235d880afe4f93b067`.
The [ITU E.212 assignment list](https://www.itu.int/dms_pub/itu-t/opb/sp/T-SP-E.212B-2023-PDF-E.pdf)
and [Vodafone roaming footprint](https://www.vodafone.de/media/downloads/pdf/roaming-footprint-iot-easy-connect.pdf)
provide additional code checks where available. Carrier names and assignments can change after review.

The picker keeps a territory's ISO code when a network uses a shared or external MCC.
The registry's operators and service-area notes identify Åland, Bonaire, French Guiana,
Guadeloupe, Jersey, Martinique, Mayotte, Norfolk Island, the Palestinian territories,
Saint Barthélemy, Saint Martin, Sint Maarten and the US Virgin Islands.
Vodafone also explicitly lists Guam, San Marino, Svalbard and Jan Mayen, and the Vatican
under the selected codes. The [Australian government's Christmas Island guide](https://www.infrastructure.gov.au/territories-regions/territories/indian-ocean-territories-christmas-island-and-cocos-keeling-islands/christmas-island/christmas-island-travel-information)
identifies Telstra, and [Orange Morocco's service-area list](https://www.orange.ma/content/download/186613/2998937/version/1/file/Villes%2Bcouvertes%2Bpar%2Bla%2B5G.pdf)
identifies Laâyoune and Dakhla in Western Sahara. Those two entries use the serving
operator's representative PLMN.

## Entries without a verified public carrier and PLMN

Antarctica (AQ), Bouvet Island (BV), Cocos (Keeling) Islands (CC), South Georgia
and the South Sandwich Islands (GS), Heard Island and McDonald Islands (HM),
British Indian Ocean Territory (IO), Pitcairn (PN), French Southern Territories
(TF) and US Minor Outlying Islands (UM) are omitted from the picker and its search
results. Previously saved country-only selections can still be displayed.
[Telenor documents a commercial base station at Troll in Antarctica](https://www.telenor.com/media/newsroom/press-releases/worlds-southernmost-base-station-to-be-established-in-antarctica/).
The source does not identify the PLMN broadcast there. On Diego Garcia,
[Sure retired the FonePlus 2G network](https://sure.io/assets/pdfs/Sure-Updates-January-2024-Final.pdf).
The registry still lists 99501 for that network. The published [Sure4G service details](https://www.sure.io/sure4g/)
do not verify that identifier for the replacement network. [UK Pitcairn travel advice](https://www.gov.uk/foreign-travel-advice/pitcairn-island/safety-and-security)
and the [Cocos travel guide](https://www.infrastructure.gov.au/territories-regions-cities/territories/indian-ocean-territories/cocos-keeling-islands/travel-information)
describe the local connectivity limitations.

Selecting a newly supported entry saves its carrier and PLMN. Selecting it again
also updates a previously saved country-only selection.

## MCC/MNC lookup

The read-only lookup groups the original snapshot's operational, temporarily
operational and allocated codes by MCC. It also includes the reviewed shared
codes used in the picker. Each MNC retains its two- or three-digit width.

## Attribution and data license

MCC/MNC reference data is adapted from MCC-MNC.dev's manually reviewed
registry, which is released under Creative Commons Attribution-ShareAlike 4.0
International (CC BY-SA 4.0). The MCC/MNC-derived catalog data in
`SimProfileDirectory.kt`, `RegistryCarrierProfiles.kt` and `CountryNetworkCodes.kt` is available under the same license. Attribution:

> Data: MCC-MNC.dev (https://mcc-mnc.dev) — CC BY-SA 4.0

The subscriber figures in the catalog are factual ranking data with source and
reporting period noted on each entry. TeleGeography's source table is available
at <https://resources.telegeography.com/mobile-monsters-the-worlds-biggest-operators>.

Sources:

- [MCC-MNC.dev data methodology and license](https://mcc-mnc.dev/about-data)
- [MCC-MNC.dev Europe operator ranking](https://mcc-mnc.dev/insights/largest-mobile-operator-europe-2026)
- [TeleGeography global operator ranking](https://resources.telegeography.com/mobile-monsters-the-worlds-biggest-operators)
- [KDDI mobile service subscription data](https://www.kddi.com/corporate/ir/finance/mobile-subscription?aid=co-ir-0001)
- [e& FY2025 UAE subscriber and market-share reporting](https://ise-prodnr-eu-west-1-data-integration.s3-eu-west-1.amazonaws.com/202603/bed5be39-293a-4ea5-b880-4ed20c2c0279.pdf)
- [Etisalat's current group identity](https://www.eand.com/en/news/27-10-26-etisalat-record-9m-2026-performance.html)

The original ranking review was dated 2026-11-27. The expanded catalog was reviewed on 2026-11-29.
