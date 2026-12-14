package com.clony

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import java.util.Locale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.niunaijun.blackbox.core.CloneHardwareIdentityStore
import top.niunaijun.blackbox.core.CloneNetworkIdentityStore
import top.niunaijun.blackbox.fake.service.VirtualDeviceIdentity

internal data class CloneHardwareIdentitySettings(
    val hideCpuGpuInfo: Boolean = false,
    val randomizeBatteryLevel: Boolean = true,
) {
    fun toStoreOptions() = CloneHardwareIdentityStore.Options(hideCpuGpuInfo, randomizeBatteryLevel)

    companion object {
        fun fromStore(options: CloneHardwareIdentityStore.Options) = CloneHardwareIdentitySettings(
            hideCpuGpuInfo = options.hideCpuGpuInfo,
            randomizeBatteryLevel = options.randomizeBatteryLevel
        )
    }
}

internal data class CloneNetworkIdentitySettings(
    val changeTelephonyIds: Boolean = true,
    val hideSimOperatorInfo: Boolean = false,
    val changeWifiMac: Boolean = true,
    val hideWifiInfo: Boolean = false,
    val hideDnsServers: Boolean = false,
    val simulateSimProfile: Boolean = false,
    val simCarrierName: String = "",
    val simCountryIso: String = "",
    val simOperatorCode: String = "",
    val simIccid: String = "",
    val matchProxyRegion: Boolean = false,
    val proxyCountryIso: String = "",
    val activeGps: String = ""
) {
    fun toStoreOptions(simPhoneNumber: String = "") = CloneNetworkIdentityStore.Options(
        changeTelephonyIds,
        hideSimOperatorInfo,
        changeWifiMac,
        hideWifiInfo,
        hideDnsServers,
        simulateSimProfile,
        simPhoneNumber,
        simCarrierName,
        simCountryIso,
        simOperatorCode,
        matchProxyRegion,
        proxyCountryIso,
        activeGps,
        simIccid
    )

    companion object {
        fun fromStore(options: CloneNetworkIdentityStore.Options) = CloneNetworkIdentitySettings(
            changeTelephonyIds = options.changeTelephonyIds,
            hideSimOperatorInfo = options.hideSimOperatorInfo,
            changeWifiMac = options.changeWifiMac,
            hideWifiInfo = options.hideWifiInfo,
            hideDnsServers = options.hideDnsServers,
            simulateSimProfile = options.simulateSimProfile,
            simCarrierName = options.simCarrierName,
            simCountryIso = options.simCountryIso,
            simOperatorCode = options.simOperatorCode,
            simIccid = options.simIccid,
            matchProxyRegion = options.matchProxyRegion,
            proxyCountryIso = options.proxyCountryIso,
            activeGps = options.activeGps
        )
    }
}

@Composable
internal fun IdentityTrackingOperationsScreen(
    appLabel: String,
    editingCloneName: String?,
    onOpenNetworkRadioIdentity: () -> Unit,
    onOpenConnectionOperatorInfo: () -> Unit,
    onOpenDeviceProfileHardware: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            IdentityScreenIntro(
                title = "Identity & tracking operations",
                description = "Review the device and connection details a copy can share with apps."
            )
        }
        item {
            Text(
                "OPERATIONS",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp)
            )
        }
        item {
            DetailActionCard(
                title = "Network & radio identity",
                description = "Mobile identifiers and network addresses",
                value = "Open",
                onClick = onOpenNetworkRadioIdentity
            )
        }
        item {
            DetailActionCard(
                title = "Connection & operator info",
                description = "Hide connection, SIM and carrier details",
                value = "Open",
                onClick = onOpenConnectionOperatorInfo
            )
        }
        item {
            DetailActionCard(
                title = "Device profile & hardware",
                description = "Control the hardware details a copy can see",
                value = "Open",
                onClick = onOpenDeviceProfileHardware
            )
        }
        item {
            Text(
                editingCloneName?.let { "Settings for $it" } ?: "Settings for new $appLabel copies",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp)
            )
        }
    }
}

@Composable
internal fun DeviceProfileHardwareScreen(
    simulationPackage: String,
    simulationUser: Int?,
    appLabel: String,
    editingCloneName: String?,
    settings: CloneHardwareIdentitySettings,
    onSettingsChange: (CloneHardwareIdentitySettings) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            IdentityScreenIntro(
                title = "Device profile & hardware",
                description = if (editingCloneName != null) {
                    "Choose which hardware details $editingCloneName shares. Changes apply when the copy starts again."
                } else {
                    "Set hardware privacy defaults for new $appLabel copies. Existing copies keep their saved settings."
                }
            )
        }
        if (simulationUser != null) {
            item { SignalCheckSimulationSettings(simulationPackage, simulationUser) }
        }
        item { IdentityGroupHeading("Hardware details") }
        item {
            IdentityToggleCard(
                title = "Hide CPU / GPU information",
                description = "Return generic CPU details and hide common graphics vendor and renderer identifiers.",
                checked = settings.hideCpuGpuInfo,
                onCheckedChange = { onSettingsChange(settings.copy(hideCpuGpuInfo = it)) }
            )
        }
        item {
            IdentityToggleCard(
                title = "Randomize battery level",
                description = "Use a stable private charge level and temperature for this copy.",
                checked = settings.randomizeBatteryLevel,
                onCheckedChange = { onSettingsChange(settings.copy(randomizeBatteryLevel = it)) }
            )
        }
    }
}

@Composable
internal fun NetworkRadioIdentityScreen(
    appLabel: String,
    editingCloneName: String?,
    settings: CloneNetworkIdentitySettings,
    onSettingsChange: (CloneNetworkIdentitySettings) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            IdentityScreenIntro(
                title = "Network & radio identity",
                description = if (editingCloneName != null) {
                    "Configure network and radio values for $editingCloneName. Changes apply the next time the copy starts."
                } else {
                    "Set network and radio defaults for new $appLabel copies. Existing copies keep their saved settings."
                }
            )
        }
        item { IdentityGroupHeading("Mobile radio") }
        item {
            IdentityToggleCard(
                title = "Change IMEI / IMSI",
                description = "Use private values for this copy. When off, IMEI and IMSI are hidden unless SIM profile emulation is active, which reports synthetic values. Clony never returns the phone's real hardware IDs.",
                checked = settings.changeTelephonyIds,
                onCheckedChange = { onSettingsChange(settings.copy(changeTelephonyIds = it)) }
            )
        }
        item { IdentityGroupHeading("Wi-Fi") }
        item {
            IdentityToggleCard(
                title = "Change Wi-Fi MAC address",
                description = "Give each copy a stable, private Wi-Fi MAC. When off, TikViral returns Android's redacted MAC value.",
                checked = settings.changeWifiMac,
                onCheckedChange = { onSettingsChange(settings.copy(changeWifiMac = it)) }
            )
        }
        item { IdentityGroupHeading("Other network identifiers") }
        item {
            IdentityStatusCard(
                title = "Change Bluetooth MAC address",
                description = "TikViral does not currently replace Bluetooth addresses.",
                status = "Unavailable",
                active = false
            )
        }
        item {
            IdentityStatusCard(
                title = "Change Ethernet MAC address",
                description = "TikViral does not currently replace Ethernet MAC addresses.",
                status = "Unavailable",
                active = false
            )
        }
    }
}

@Composable
internal fun ConnectionOperatorInfoScreen(
    appLabel: String,
    editingCloneName: String?,
    simulationPackage: String,
    simulationUserId: Int,
    simulationNumberIsPreview: Boolean,
    settings: CloneNetworkIdentitySettings,
    onSettingsChange: (CloneNetworkIdentitySettings) -> Unit
) {
    val context = LocalContext.current
    val countries = SimProfileDirectory.countries
    val selectedCountry = remember(settings.simCountryIso) {
        countries.firstOrNull { it.iso.equals(settings.simCountryIso.trim(), ignoreCase = true) }
    }
    val selectedSimProfile = selectedCountry?.carrier?.takeIf {
        it.carrierName == settings.simCarrierName && it.operatorCode == settings.simOperatorCode
    }
    val hasConfiguredSimProfile = settings.simulateSimProfile &&
        settings.simCountryIso.matches(Regex("(?i)[a-z]{2}")) &&
        settings.simCarrierName.isNotBlank() &&
        settings.simOperatorCode.matches(Regex("[0-9]{5,6}"))
    val simulatedPhoneNumber = remember(
        settings.simulateSimProfile,
        settings.simCountryIso,
        settings.simCarrierName,
        settings.simOperatorCode,
        simulationPackage,
        simulationUserId
    ) {
        if (hasConfiguredSimProfile) {
            VirtualDeviceIdentity.getProfilePhoneNumber(
                context,
                simulationPackage,
                simulationUserId,
                settings.simCountryIso
            )
        } else {
            null
        }
    }
    var showSimProfilePicker by remember { mutableStateOf(false) }
    var showNetworkCodes by remember(selectedCountry?.iso) { mutableStateOf(false) }
    var enableProfileAfterPick by remember { mutableStateOf(false) }
    var showIccidEditor by remember { mutableStateOf(false) }
    var iccidDraft by remember(settings.simIccid) { mutableStateOf(settings.simIccid) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            IdentityScreenIntro(
                title = "Connection & operator info",
                description = if (editingCloneName != null) {
                    "Choose which connection and carrier details $editingCloneName can share. Changes apply when the copy starts again."
                } else {
                    "Set connection and carrier privacy defaults for new $appLabel copies. Existing copies keep their saved settings."
                }
            )
        }
        item { IdentityGroupHeading("Connection details") }
        item {
            IdentityStatusCard(
                title = "SIM and network country",
                description = if (settings.simulateSimProfile && selectedSimProfile != null) {
                    "This copy reports ${selectedSimProfile.countryName}, ${selectedSimProfile.carrierName}, MCC/MNC ${selectedSimProfile.operatorCode}, a phone number, a ready SIM state, and synthetic SIM identifiers. Its time zone follows the selected SIM country."
                } else if (settings.simulateSimProfile && selectedCountry != null && selectedCountry.carrier == null) {
                    "Only ${selectedCountry?.name ?: "the selected country"} is available in the catalog. This copy reports its SIM and network country and matching time zone; no carrier, phone number, or ready-SIM state is bundled."
                } else if (settings.simulateSimProfile && selectedCountry != null) {
                    "This copy reports ${selectedCountry.name} (${selectedCountry.iso.uppercase(Locale.ROOT)}) as its SIM and network country, and uses a matching time zone."
                } else if (settings.simulateSimProfile) {
                    "The saved SIM profile is not in the current catalog. Choose a supported country to continue."
                } else if (settings.matchProxyRegion) {
                    "This copy reports ${settings.proxyCountryIso.uppercase(Locale.ROOT)} for SIM and network country, and suppresses local SIM, operator and cell details."
                } else {
                    "This copy reports the device's SIM and network country."
                },
                status = when {
                    settings.simulateSimProfile && selectedSimProfile != null -> "SIM profile"
                    settings.simulateSimProfile && selectedCountry != null -> "Country only"
                    settings.simulateSimProfile -> "Choose country"
                    settings.matchProxyRegion -> "Proxy matched"
                    else -> "Device region"
                },
                active = settings.simulateSimProfile || settings.matchProxyRegion
            )
        }
        item {
            IdentityToggleCard(
                title = "Simulate SIM profile",
                description = if (settings.simulateSimProfile && selectedSimProfile != null) {
                    "Report the carrier, country, MCC/MNC, SPN, phone number, and ready SIM state. IMSI and IMEI are synthetic; the SIM serial uses a unique generated value or your custom ICCID. The time zone follows the SIM country; GPS and proxy routing stay unchanged."
                } else if (settings.simulateSimProfile && selectedCountry != null) {
                    "No bundled carrier is selected for this country. Only its SIM/network country and time zone will be reported. Choose a bundled carrier to simulate a phone number and ready SIM state."
                } else {
                    "Choose the SIM and network country. When enabled, the time zone follows that country. Countries with a bundled carrier also provide carrier details."
                },
                checked = settings.simulateSimProfile,
                onCheckedChange = { enabled ->
                    if (!enabled) {
                        onSettingsChange(settings.copy(simulateSimProfile = false))
                    } else if (selectedCountry != null) {
                        onSettingsChange(settings.copy(simulateSimProfile = true))
                    } else {
                        enableProfileAfterPick = true
                        showSimProfilePicker = true
                    }
                }
            )
        }
        item {
            DetailActionCard(
                title = "Country and carrier",
                description = selectedCountry?.details ?: "Choose the country reported by this copy.",
                value = selectedCountry?.name ?: "Choose",
                onClick = { showSimProfilePicker = true }
            )
        }
        if (hasConfiguredSimProfile) {
            item {
                DetailActionCard(
                    title = "Synthetic phone number",
                    description = when {
                        simulatedPhoneNumber == null -> "No synthetic number format is available for this country."
                        simulationNumberIsPreview -> "Preview for the next copy. Each copy gets its own number. Tap to copy."
                        else -> "Tap to copy this copy's generated SIM number."
                    },
                    value = simulatedPhoneNumber ?: "Unavailable",
                    enabled = simulatedPhoneNumber != null,
                    onClick = {
                        simulatedPhoneNumber?.let { phoneNumber ->
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            if (clipboard != null) {
                                clipboard.setPrimaryClip(
                                    ClipData.newPlainText("Synthetic SIM phone number", phoneNumber)
                                )
                                Toast.makeText(context, "Phone number copied", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            }
        }
        if (settings.simulateSimProfile && selectedSimProfile != null) {
            item {
                DetailActionCard(
                    title = "SIM serial / ICCID",
                    description = if (settings.simIccid.isBlank()) {
                        "Use a unique synthetic serial for this copy, or enter a custom 19–20 digit ICCID."
                    } else {
                        "This copy reports the configured synthetic SIM serial. Enter 19–20 digits, or switch back to a generated value."
                    },
                    value = settings.simIccid.ifBlank { "Generated per copy" },
                    onClick = {
                        iccidDraft = settings.simIccid
                        showIccidEditor = true
                    }
                )
            }
        }
        item {
            DetailActionCard(
                title = "Clony permissions",
                description = "Manage the Android permissions shared by apps running inside Clony.",
                value = "Open settings",
                onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)))
                }
            )
        }
        item(key = "mock-gps-${selectedCountry?.iso.orEmpty()}") {
            MockGpsControl(selectedCountry?.let { simRegionLocations[it.iso] }, settings.activeGps) {
                onSettingsChange(settings.copy(activeGps = it))
            }
        }
        if (selectedCountry != null) {
            item {
                DetailActionCard(
                    title = "MCC/MNC reference",
                    description = "Look up mobile network codes for ${selectedCountry.name}.",
                    value = "View",
                    onClick = { showNetworkCodes = true }
                )
            }
        }
        item {
            IdentityToggleCard(
                title = "Hide Wi-Fi info",
                description = "Hide SSID and BSSID, and return no scan or saved-network list to the copy.",
                checked = settings.hideWifiInfo,
                onCheckedChange = { onSettingsChange(settings.copy(hideWifiInfo = it)) }
            )
        }
        item {
            IdentityToggleCard(
                title = "Hide DNS servers",
                description = "Hide DNS server addresses from connectivity APIs. DNS lookups continue over the copy's current connection.",
                checked = settings.hideDnsServers,
                onCheckedChange = { onSettingsChange(settings.copy(hideDnsServers = it)) }
            )
        }
    }

    if (showNetworkCodes && selectedCountry != null) {
        val groups = countryNetworkCodes[selectedCountry.iso].orEmpty()
        AlertDialog(
            onDismissRequest = { showNetworkCodes = false },
            title = { Text("${selectedCountry.name} network codes") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (groups.isEmpty()) {
                        item { Text("No operational or allocated MCC/MNC pair is listed for this country in the bundled registry.") }
                    }
                    items(groups, key = NetworkCodeGroup::mcc) { group ->
                        Column {
                            Text("MCC ${group.mcc}", fontWeight = FontWeight.SemiBold)
                            Text("MNC ${group.mncs}")
                        }
                    }
                    item { Text("Source: MCC-MNC.dev · CC BY-SA 4.0", style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showNetworkCodes = false }) { Text("Close") }
            }
        )
    }

    if (showSimProfilePicker) {
        SimProfilePickerDialog(
            countries = SimProfileDirectory.pickerCountries,
            onDismiss = {
                showSimProfilePicker = false
                enableProfileAfterPick = false
            },
            onSelect = { country ->
                onSettingsChange(
                    settings.copy(
                        simulateSimProfile = settings.simulateSimProfile || enableProfileAfterPick,
                        simCarrierName = country.carrier?.carrierName.orEmpty(),
                        simCountryIso = country.iso,
                        simOperatorCode = country.carrier?.operatorCode.orEmpty(),
                        simIccid = ""
                    )
                )
                showSimProfilePicker = false
                enableProfileAfterPick = false
            }
        )
    }

    if (showIccidEditor) {
        val normalizedIccid = iccidDraft.filter(Char::isDigit)
        val validIccid = normalizedIccid.isEmpty() || normalizedIccid.length in 19..20
        AlertDialog(
            onDismissRequest = { showIccidEditor = false },
            title = { Text("SIM serial / ICCID") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Leave this blank to generate a different synthetic ICCID for each copy.")
                    OutlinedTextField(
                        value = iccidDraft,
                        onValueChange = { value ->
                            iccidDraft = value.filter(Char::isDigit).take(20)
                        },
                        label = { Text("Custom ICCID") },
                        supportingText = {
                            Text(if (validIccid) "Usually 19–20 digits" else "Enter 19 or 20 digits")
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        onSettingsChange(settings.copy(simIccid = ""))
                        showIccidEditor = false
                    }) { Text("Generate per copy") }
                    TextButton(
                        enabled = validIccid,
                        onClick = {
                            onSettingsChange(settings.copy(simIccid = normalizedIccid))
                            showIccidEditor = false
                        }
                    ) { Text("Save") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showIccidEditor = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SimProfilePickerDialog(
    countries: List<SimCountryOption>,
    onDismiss: () -> Unit,
    onSelect: (SimCountryOption) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filteredCountries = remember(query, countries) {
        val term = query.trim()
        countries.filter { country ->
            country.name.contains(term, ignoreCase = true) ||
                country.iso.contains(term, ignoreCase = true) ||
                country.carrier?.carrierName?.contains(term, ignoreCase = true) == true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a country") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search country or carrier") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    if (filteredCountries.isEmpty()) {
                        item {
                            Text(
                                "No supported country matches that search.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    } else {
                        items(filteredCountries, key = SimCountryOption::iso) { country ->
                            TextButton(
                                onClick = { onSelect(country) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        "${country.name} (${country.iso.uppercase(Locale.ROOT)})",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        country.details,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun IdentityToggleCard(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        onClick = { onCheckedChange(!checked) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 78.dp).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.semantics { contentDescription = title }
            )
        }
    }
}

@Composable
private fun IdentityScreenIntro(title: String, description: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun IdentityGroupHeading(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp)
    )
}

@Composable
private fun IdentityStatusCard(
    title: String,
    description: String,
    status: String,
    active: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 82.dp).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(12.dp))
            Surface(
                shape = CircleShape,
                color = if (active) MaterialTheme.colorScheme.tertiaryContainer
                else MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    status,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (active) MaterialTheme.colorScheme.onTertiaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
