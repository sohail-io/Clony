package com.clony

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import java.util.UUID
import top.niunaijun.blackbox.core.CloneBuildPropsStore

private fun String.defaultIfBlankWhen(enabled: Boolean, defaultValue: () -> String): String =
    if (enabled) ifBlank(defaultValue) else this

internal data class CloneBuildProps(
    val deviceName: String = "",
    val manufacturer: String = "",
    val brand: String = "",
    val model: String = "",
    val product: String = "",
    val device: String = "",
    val board: String = "",
    val radio: String = "",
    val bootloader: String = "",
    val fingerprint: String = "",
    val build: String = "",
    val host: String = "",
    val time: String = "",
    val osVersion: String = "",
    val release: String = "",
    val sdkInt: String = "",
    val hardware: String = "",
    val display: String = "",
    val tags: String = "",
    val type: String = "",
    val user: String = "",
    val sku: String = "",
    val odmSku: String = "",
    val socManufacturer: String = "",
    val socModel: String = "",
    val supportedAbis: String = "",
    val supported32BitAbis: String = "",
    val supported64BitAbis: String = "",
    val baseOs: String = "",
    val codename: String = "",
    val incremental: String = "",
    val previewSdkInt: String = "",
    val securityPatch: String = "",
    val mediaPerformanceClass: String = "",
    val releaseOrCodename: String = "",
    val releaseOrPreviewDisplay: String = "",
    val sdkIntFull: String = "",
    val hardwareEgl: String = "",
    val hardwareVulkan: String = "",
    val hardwareGralloc: String = "",
    val bootHardware: String = "",
    val serial: String = "",
    val strongboxManufacturer: String = "",
    val strongboxModel: String = "",
    val productSystemDevice: String = "",
    val productSystemName: String = "",
    val productSystemExtDevice: String = "",
    val productSystemExtName: String = "",
    val productProductDevice: String = "",
    val productProductName: String = "",
    val productVendorDevice: String = "",
    val productVendorName: String = "",
    val productOdmDevice: String = "",
    val productOdmName: String = "",
    val productSystemDlkmDevice: String = "",
    val productSystemDlkmModel: String = "",
    val productSystemDlkmName: String = "",
    val productVendorDlkmDevice: String = "",
    val productVendorDlkmModel: String = "",
    val productVendorDlkmName: String = ""
) {
    val overrideCount: Int
        get() = toValues().count(String::isNotBlank)

    fun toValues(): Array<String> = arrayOf(
        deviceName,
        manufacturer,
        brand,
        model,
        product,
        device,
        board,
        radio,
        bootloader,
        fingerprint,
        build,
        host,
        time,
        osVersion,
        release,
        sdkInt,
        hardware,
        display,
        tags,
        type,
        user,
        sku,
        odmSku,
        socManufacturer,
        socModel,
        supportedAbis,
        supported32BitAbis,
        supported64BitAbis,
        baseOs,
        codename,
        incremental,
        previewSdkInt,
        securityPatch,
        mediaPerformanceClass,
        releaseOrCodename,
        releaseOrPreviewDisplay,
        sdkIntFull,
        hardwareEgl,
        hardwareVulkan,
        hardwareGralloc,
        bootHardware,
        serial,
        strongboxManufacturer,
        strongboxModel,
        productSystemDevice,
        productSystemName,
        productSystemExtDevice,
        productSystemExtName,
        productProductDevice,
        productProductName,
        productVendorDevice,
        productVendorName,
        productOdmDevice,
        productOdmName,
        productSystemDlkmDevice,
        productSystemDlkmModel,
        productSystemDlkmName,
        productVendorDlkmDevice,
        productVendorDlkmModel,
        productVendorDlkmName
    )

    fun normalized(): CloneBuildProps {
        val sharedModel = model.trim().ifBlank { deviceName.trim() }
        return copy(
            deviceName = deviceName.trim(),
            manufacturer = manufacturer.trim(),
            brand = brand.trim(),
            model = model.trim(),
            product = product.trim(),
            device = device.trim(),
            board = board.trim(),
            radio = radio.trim(),
            bootloader = bootloader.trim(),
            fingerprint = fingerprint.trim(),
            build = build.trim(),
            host = host.trim(),
            time = time.trim(),
            osVersion = osVersion.trim(),
            release = release.trim(),
            sdkInt = sdkInt.trim(),
            hardware = hardware.trim(),
            display = display.trim(),
            tags = tags.trim(),
            type = type.trim(),
            user = user.trim(),
            sku = sku.trim(),
            odmSku = odmSku.trim(),
            socManufacturer = socManufacturer.trim(),
            socModel = socModel.trim(),
            supportedAbis = supportedAbis.trim(),
            supported32BitAbis = supported32BitAbis.trim(),
            supported64BitAbis = supported64BitAbis.trim(),
            baseOs = baseOs.trim(),
            codename = codename.trim(),
            incremental = incremental.trim(),
            previewSdkInt = previewSdkInt.trim(),
            securityPatch = securityPatch.trim(),
            mediaPerformanceClass = mediaPerformanceClass.trim(),
            releaseOrCodename = releaseOrCodename.trim(),
            releaseOrPreviewDisplay = releaseOrPreviewDisplay.trim(),
            sdkIntFull = sdkIntFull.trim(),
            hardwareEgl = hardwareEgl.trim(),
            hardwareVulkan = hardwareVulkan.trim(),
            hardwareGralloc = hardwareGralloc.trim(),
            bootHardware = bootHardware.trim(),
            serial = serial.trim(),
            strongboxManufacturer = strongboxManufacturer.trim(),
            strongboxModel = strongboxModel.trim(),
            productSystemDevice = productSystemDevice.trim(),
            productSystemName = productSystemName.trim(),
            productSystemExtDevice = productSystemExtDevice.trim(),
            productSystemExtName = productSystemExtName.trim(),
            productProductDevice = productProductDevice.trim(),
            productProductName = productProductName.trim(),
            productVendorDevice = productVendorDevice.trim(),
            productVendorName = productVendorName.trim(),
            productOdmDevice = productOdmDevice.trim(),
            productOdmName = productOdmName.trim(),
            productSystemDlkmDevice = productSystemDlkmDevice.trim(),
            productSystemDlkmModel = sharedModel,
            productSystemDlkmName = productSystemDlkmName.trim(),
            productVendorDlkmDevice = productVendorDlkmDevice.trim(),
            productVendorDlkmModel = sharedModel,
            productVendorDlkmName = productVendorDlkmName.trim()
        )
    }

    fun withDefaults(
        defaults: CloneBuildProps,
        includePartitionIdentity: Boolean = true
    ): CloneBuildProps = copy(
        deviceName = deviceName.ifBlank { defaults.deviceName },
        manufacturer = manufacturer.ifBlank { defaults.manufacturer },
        brand = brand.ifBlank { defaults.brand },
        model = model.ifBlank { defaults.model },
        product = product.ifBlank { defaults.product },
        device = device.ifBlank { defaults.device },
        board = board.ifBlank { defaults.board },
        radio = radio.ifBlank { defaults.radio },
        bootloader = bootloader.ifBlank { defaults.bootloader },
        fingerprint = fingerprint.ifBlank { defaults.fingerprint },
        build = build.ifBlank { defaults.build },
        host = host.ifBlank { defaults.host },
        time = time.ifBlank { defaults.time },
        osVersion = osVersion.ifBlank { defaults.osVersion },
        release = release.ifBlank { defaults.release },
        sdkInt = sdkInt.ifBlank { defaults.sdkInt },
        hardware = hardware.ifBlank { defaults.hardware },
        display = display.ifBlank { defaults.display },
        tags = tags.ifBlank { defaults.tags },
        type = type.ifBlank { defaults.type },
        user = user.ifBlank { defaults.user },
        sku = sku.ifBlank { defaults.sku },
        odmSku = odmSku.ifBlank { defaults.odmSku },
        socManufacturer = socManufacturer.ifBlank { defaults.socManufacturer },
        socModel = socModel.ifBlank { defaults.socModel },
        supportedAbis = supportedAbis.ifBlank { defaults.supportedAbis },
        supported32BitAbis = supported32BitAbis.ifBlank { defaults.supported32BitAbis },
        supported64BitAbis = supported64BitAbis.ifBlank { defaults.supported64BitAbis },
        baseOs = baseOs.ifBlank { defaults.baseOs },
        codename = codename.ifBlank { defaults.codename },
        incremental = incremental.ifBlank { defaults.incremental },
        previewSdkInt = previewSdkInt.ifBlank { defaults.previewSdkInt },
        securityPatch = securityPatch.ifBlank { defaults.securityPatch },
        mediaPerformanceClass = mediaPerformanceClass.ifBlank { defaults.mediaPerformanceClass },
        releaseOrCodename = releaseOrCodename.ifBlank { defaults.releaseOrCodename },
        releaseOrPreviewDisplay = releaseOrPreviewDisplay.ifBlank { defaults.releaseOrPreviewDisplay },
        sdkIntFull = sdkIntFull.ifBlank { defaults.sdkIntFull },
        hardwareEgl = hardwareEgl.ifBlank { defaults.hardwareEgl },
        hardwareVulkan = hardwareVulkan.ifBlank { defaults.hardwareVulkan },
        hardwareGralloc = hardwareGralloc.ifBlank { defaults.hardwareGralloc },
        bootHardware = bootHardware.ifBlank { defaults.bootHardware },
        serial = serial.ifBlank { defaults.serial },
        strongboxManufacturer = strongboxManufacturer.ifBlank { defaults.strongboxManufacturer },
        strongboxModel = strongboxModel.ifBlank { defaults.strongboxModel },
        productSystemDevice = productSystemDevice.defaultIfBlankWhen(includePartitionIdentity) { defaults.productSystemDevice },
        productSystemName = productSystemName.defaultIfBlankWhen(includePartitionIdentity) { defaults.productSystemName },
        productSystemExtDevice = productSystemExtDevice.defaultIfBlankWhen(includePartitionIdentity) { defaults.productSystemExtDevice },
        productSystemExtName = productSystemExtName.defaultIfBlankWhen(includePartitionIdentity) { defaults.productSystemExtName },
        productProductDevice = productProductDevice.defaultIfBlankWhen(includePartitionIdentity) { defaults.productProductDevice },
        productProductName = productProductName.defaultIfBlankWhen(includePartitionIdentity) { defaults.productProductName },
        productVendorDevice = productVendorDevice.defaultIfBlankWhen(includePartitionIdentity) { defaults.productVendorDevice },
        productVendorName = productVendorName.defaultIfBlankWhen(includePartitionIdentity) { defaults.productVendorName },
        productOdmDevice = productOdmDevice.defaultIfBlankWhen(includePartitionIdentity) { defaults.productOdmDevice },
        productOdmName = productOdmName.defaultIfBlankWhen(includePartitionIdentity) { defaults.productOdmName },
        productSystemDlkmDevice = productSystemDlkmDevice.defaultIfBlankWhen(includePartitionIdentity) { defaults.productSystemDlkmDevice },
        productSystemDlkmModel = productSystemDlkmModel.defaultIfBlankWhen(includePartitionIdentity) { defaults.productSystemDlkmModel },
        productSystemDlkmName = productSystemDlkmName.defaultIfBlankWhen(includePartitionIdentity) { defaults.productSystemDlkmName },
        productVendorDlkmDevice = productVendorDlkmDevice.defaultIfBlankWhen(includePartitionIdentity) { defaults.productVendorDlkmDevice },
        productVendorDlkmModel = productVendorDlkmModel.defaultIfBlankWhen(includePartitionIdentity) { defaults.productVendorDlkmModel },
        productVendorDlkmName = productVendorDlkmName.defaultIfBlankWhen(includePartitionIdentity) { defaults.productVendorDlkmName }
    )

    companion object {
        fun fromValues(values: Array<String?>?): CloneBuildProps {
            if (values == null || values.size !in 14..60) return CloneBuildProps()
            return CloneBuildProps(
                deviceName = values[0].orEmpty(),
                manufacturer = values[1].orEmpty(),
                brand = values[2].orEmpty(),
                model = values[3].orEmpty(),
                product = values[4].orEmpty(),
                device = values[5].orEmpty(),
                board = values[6].orEmpty(),
                radio = values[7].orEmpty(),
                bootloader = values[8].orEmpty(),
                fingerprint = values[9].orEmpty(),
                build = values[10].orEmpty(),
                host = values[11].orEmpty(),
                time = values[12].orEmpty(),
                osVersion = values[13].orEmpty(),
                release = values.getOrNull(14).orEmpty(),
                sdkInt = values.getOrNull(15).orEmpty(),
                hardware = values.getOrNull(16).orEmpty(),
                display = values.getOrNull(17).orEmpty(),
                tags = values.getOrNull(18).orEmpty(),
                type = values.getOrNull(19).orEmpty(),
                user = values.getOrNull(20).orEmpty(),
                sku = values.getOrNull(21).orEmpty(),
                odmSku = values.getOrNull(22).orEmpty(),
                socManufacturer = values.getOrNull(23).orEmpty(),
                socModel = values.getOrNull(24).orEmpty(),
                supportedAbis = values.getOrNull(25).orEmpty(),
                supported32BitAbis = values.getOrNull(26).orEmpty(),
                supported64BitAbis = values.getOrNull(27).orEmpty(),
                baseOs = values.getOrNull(28).orEmpty(),
                codename = values.getOrNull(29).orEmpty(),
                incremental = values.getOrNull(30).orEmpty(),
                previewSdkInt = values.getOrNull(31).orEmpty(),
                securityPatch = values.getOrNull(32).orEmpty(),
                mediaPerformanceClass = values.getOrNull(33).orEmpty(),
                releaseOrCodename = values.getOrNull(34).orEmpty(),
                releaseOrPreviewDisplay = values.getOrNull(35).orEmpty(),
                sdkIntFull = values.getOrNull(36).orEmpty(),
                hardwareEgl = values.getOrNull(37).orEmpty(),
                hardwareVulkan = values.getOrNull(38).orEmpty(),
                hardwareGralloc = values.getOrNull(39).orEmpty(),
                bootHardware = values.getOrNull(40).orEmpty(),
                serial = values.getOrNull(41).orEmpty(),
                strongboxManufacturer = values.getOrNull(42).orEmpty(),
                strongboxModel = values.getOrNull(43).orEmpty(),
                productSystemDevice = values.getOrNull(44).orEmpty(),
                productSystemName = values.getOrNull(45).orEmpty(),
                productSystemExtDevice = values.getOrNull(46).orEmpty(),
                productSystemExtName = values.getOrNull(47).orEmpty(),
                productProductDevice = values.getOrNull(48).orEmpty(),
                productProductName = values.getOrNull(49).orEmpty(),
                productVendorDevice = values.getOrNull(50).orEmpty(),
                productVendorName = values.getOrNull(51).orEmpty(),
                productOdmDevice = values.getOrNull(52).orEmpty(),
                productOdmName = values.getOrNull(53).orEmpty(),
                productSystemDlkmDevice = values.getOrNull(54).orEmpty(),
                productSystemDlkmModel = values.getOrNull(55).orEmpty(),
                productSystemDlkmName = values.getOrNull(56).orEmpty(),
                productVendorDlkmDevice = values.getOrNull(57).orEmpty(),
                productVendorDlkmModel = values.getOrNull(58).orEmpty(),
                productVendorDlkmName = values.getOrNull(59).orEmpty()
            )
        }

        fun deviceDefaults(context: Context): CloneBuildProps {
            val deviceName = Settings.Global.getString(context.contentResolver, "device_name")
                ?.takeIf(String::isNotBlank) ?: Build.MODEL
            return CloneBuildProps(
                deviceName = deviceName,
                manufacturer = Build.MANUFACTURER,
                brand = Build.BRAND,
                model = Build.MODEL,
                product = Build.PRODUCT,
                device = Build.DEVICE,
                board = Build.BOARD,
                radio = Build.getRadioVersion().orEmpty(),
                bootloader = Build.BOOTLOADER,
                fingerprint = Build.FINGERPRINT,
                build = Build.ID,
                host = Build.HOST,
                time = Build.TIME.toString(),
                osVersion = System.getProperty("os.version").orEmpty(),
                release = Build.VERSION.RELEASE.orEmpty(),
                sdkInt = Build.VERSION.SDK_INT.toString(),
                hardware = Build.HARDWARE,
                display = Build.DISPLAY.orEmpty(),
                tags = Build.TAGS.orEmpty(),
                type = Build.TYPE.orEmpty(),
                user = Build.USER.orEmpty(),
                sku = Build.SKU.orEmpty().takeUnless { it == Build.UNKNOWN }.orEmpty(),
                odmSku = Build.ODM_SKU.orEmpty().takeUnless { it == Build.UNKNOWN }.orEmpty(),
                socManufacturer = Build.SOC_MANUFACTURER.orEmpty()
                    .takeUnless { it == Build.UNKNOWN }.orEmpty(),
                socModel = Build.SOC_MODEL.orEmpty().takeUnless { it == Build.UNKNOWN }.orEmpty(),
                supportedAbis = Build.SUPPORTED_ABIS.joinToString(","),
                supported32BitAbis = Build.SUPPORTED_32_BIT_ABIS.joinToString(","),
                supported64BitAbis = Build.SUPPORTED_64_BIT_ABIS.joinToString(","),
                baseOs = Build.VERSION.BASE_OS.orEmpty(),
                codename = Build.VERSION.CODENAME.orEmpty(),
                incremental = Build.VERSION.INCREMENTAL.orEmpty(),
                previewSdkInt = Build.VERSION.PREVIEW_SDK_INT.toString(),
                securityPatch = Build.VERSION.SECURITY_PATCH.orEmpty(),
                mediaPerformanceClass = Build.VERSION.MEDIA_PERFORMANCE_CLASS.toString(),
                releaseOrCodename = Build.VERSION.RELEASE_OR_CODENAME.orEmpty(),
                releaseOrPreviewDisplay = Build.VERSION.RELEASE_OR_PREVIEW_DISPLAY.orEmpty(),
                sdkIntFull = readStaticField(Build.VERSION::class.java, "SDK_INT_FULL"),
                hardwareEgl = readSystemProperty("ro.hardware.egl"),
                hardwareVulkan = readSystemProperty("ro.hardware.vulkan"),
                hardwareGralloc = readSystemProperty("ro.hardware.gralloc"),
                bootHardware = readSystemProperty("ro.boot.hardware"),
                serial = "",
                strongboxManufacturer = readStaticField(Build::class.java, "STRONGBOX_MANUFACTURER"),
                strongboxModel = readStaticField(Build::class.java, "STRONGBOX_MODEL"),
                productSystemDevice = readSystemProperty("ro.product.system.device"),
                productSystemName = readSystemProperty("ro.product.system.name"),
                productSystemExtDevice = readSystemProperty("ro.product.system_ext.device"),
                productSystemExtName = readSystemProperty("ro.product.system_ext.name"),
                productProductDevice = readSystemProperty("ro.product.product.device"),
                productProductName = readSystemProperty("ro.product.product.name"),
                productVendorDevice = readSystemProperty("ro.product.vendor.device"),
                productVendorName = readSystemProperty("ro.product.vendor.name"),
                productOdmDevice = readSystemProperty("ro.product.odm.device"),
                productOdmName = readSystemProperty("ro.product.odm.name"),
                productSystemDlkmDevice = readSystemProperty("ro.product.system_dlkm.device"),
                productSystemDlkmModel = readSystemProperty("ro.product.system_dlkm.model"),
                productSystemDlkmName = readSystemProperty("ro.product.system_dlkm.name"),
                productVendorDlkmDevice = readSystemProperty("ro.product.vendor_dlkm.device"),
                productVendorDlkmModel = readSystemProperty("ro.product.vendor_dlkm.model"),
                productVendorDlkmName = readSystemProperty("ro.product.vendor_dlkm.name")
            )
        }

        private fun readStaticField(owner: Class<*>, name: String): String = try {
            owner.getField(name).get(null)?.toString().orEmpty()
        } catch (_: ReflectiveOperationException) {
            ""
        } catch (_: RuntimeException) {
            ""
        }

        private fun readSystemProperty(name: String): String = try {
            val owner = Class.forName("android.os.SystemProperties")
            val get = owner.getDeclaredMethod("get", String::class.java)
            get.isAccessible = true
            (get.invoke(null, name) as? String).orEmpty()
        } catch (_: ReflectiveOperationException) {
            ""
        } catch (_: RuntimeException) {
            ""
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun CloneBuildPropsDialog(
    appLabel: String,
    initialProps: CloneBuildProps,
    onDismiss: () -> Unit,
    onSave: (CloneBuildProps) -> Unit
) {
    val context = LocalContext.current
    val defaults = remember(context) { CloneBuildProps.deviceDefaults(context) }
    var props by remember(appLabel, initialProps, defaults) {
        mutableStateOf(
            initialProps.copy(
                hardwareEgl = defaults.hardwareEgl,
                hardwareVulkan = defaults.hardwareVulkan,
                hardwareGralloc = defaults.hardwareGralloc
            )
        )
    }
    var showProfiles by remember { mutableStateOf(false) }
    val normalized = props.normalized()
    val sharedProductModel = props.model.ifBlank { props.deviceName.ifBlank { defaults.model } }
    val valid = CloneBuildPropsStore.isValid(normalized.toValues())
    val targetSdkInt = defaults.sdkInt.toIntOrNull()
    val matchingProfiles = if (targetSdkInt == null) {
        emptyList()
    } else {
        cloneBuildProfiles.filter { it.props.sdkInt.toIntOrNull() == targetSdkInt }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 780.dp).padding(horizontal = 20.dp)
        ) {
            Text("Build props", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Build props you set override TikViral's virtual values for $appLabel. Gray values are examples. Blank fields keep TikViral's default.")
                Text("Model applies to Build.MODEL and all product partitions. Device and Product can be overridden per partition. Hardware applies to Build.HARDWARE and ro.hardware.")
                val configuredSdk = props.sdkInt.toIntOrNull()
                val deviceSdk = defaults.sdkInt.toIntOrNull()
                if (configuredSdk != null && deviceSdk != null && configuredSdk != deviceSdk) {
                    Text(
                        "These saved props target API $configuredSdk; this device runs API $deviceSdk. Choose a matching profile or use device values to match the phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                OutlinedButton(
                    onClick = { showProfiles = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Choose matching phone profile · ${matchingProfiles.size}")
                }
                OutlinedButton(
                    onClick = { props = props.withDefaults(defaults) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Fill blank fields with device values")
                }
                BuildPropField("Device name", props.deviceName, defaults.deviceName) {
                    props = props.copy(deviceName = it)
                }
                BuildPropField("Manufacturer", props.manufacturer, defaults.manufacturer) {
                    props = props.copy(manufacturer = it)
                }
                BuildPropField("Brand", props.brand, defaults.brand) {
                    props = props.copy(brand = it)
                }
                BuildPropField("Model", props.model, defaults.model) {
                    props = props.copy(model = it)
                }
                BuildPropField("Product", props.product, defaults.product) {
                    props = props.copy(product = it)
                }
                BuildPropField("Device", props.device, defaults.device) {
                    props = props.copy(device = it)
                }
                BuildPropField("Hardware", props.hardware, defaults.hardware) {
                    props = props.copy(hardware = it)
                }
                BuildPropField("Board", props.board, defaults.board) {
                    props = props.copy(board = it)
                }
                BuildPropField("Radio", props.radio, defaults.radio) {
                    props = props.copy(radio = it)
                }
                BuildPropField("Bootloader", props.bootloader, defaults.bootloader) {
                    props = props.copy(bootloader = it)
                }
                BuildPropField("Fingerprint", props.fingerprint, defaults.fingerprint) {
                    props = props.copy(fingerprint = it)
                }
                BuildPropField("Build", props.build, defaults.build) {
                    props = props.copy(build = it)
                }
                BuildPropField("Host", props.host, defaults.host) {
                    props = props.copy(host = it)
                }
                BuildPropField("Time", props.time, defaults.time, isTime = true) {
                    props = props.copy(time = it)
                }
                BuildPropField("OS version", props.osVersion, defaults.osVersion) {
                    props = props.copy(osVersion = it)
                }
                BuildPropField("Build.VERSION.RELEASE", props.release, defaults.release) {
                    props = props.copy(release = it)
                }
                BuildPropField("Build.VERSION.SDK_INT", props.sdkInt, defaults.sdkInt, isSdkInt = true) {
                    props = props.copy(sdkInt = it)
                }
                Text("Additional Build fields")
                BuildPropField("Build.DISPLAY", props.display, defaults.display) {
                    props = props.copy(display = it)
                }
                BuildPropField("Build.TAGS", props.tags, defaults.tags) {
                    props = props.copy(tags = it)
                }
                BuildPropField("Build.TYPE", props.type, defaults.type) {
                    props = props.copy(type = it)
                }
                BuildPropField("Build.USER", props.user, defaults.user) {
                    props = props.copy(user = it)
                }
                BuildPropField("Build.SKU", props.sku, defaults.sku) {
                    props = props.copy(sku = it)
                }
                BuildPropField("Build.ODM_SKU", props.odmSku, defaults.odmSku) {
                    props = props.copy(odmSku = it)
                }
                BuildPropField("Build.SOC_MANUFACTURER", props.socManufacturer, defaults.socManufacturer) {
                    props = props.copy(socManufacturer = it)
                }
                BuildPropField("Build.SOC_MODEL", props.socModel, defaults.socModel) {
                    props = props.copy(socModel = it)
                }
                BuildPropField("Build.SUPPORTED_ABIS (comma-separated)", props.supportedAbis, defaults.supportedAbis) {
                    props = props.copy(supportedAbis = it)
                }
                BuildPropField("Build.SUPPORTED_32_BIT_ABIS (comma-separated)", props.supported32BitAbis, defaults.supported32BitAbis) {
                    props = props.copy(supported32BitAbis = it)
                }
                BuildPropField("Build.SUPPORTED_64_BIT_ABIS (comma-separated)", props.supported64BitAbis, defaults.supported64BitAbis) {
                    props = props.copy(supported64BitAbis = it)
                }
                BuildPropField("Build.VERSION.BASE_OS", props.baseOs, defaults.baseOs) {
                    props = props.copy(baseOs = it)
                }
                BuildPropField("Build.VERSION.CODENAME", props.codename, defaults.codename) {
                    props = props.copy(codename = it)
                }
                BuildPropField("Build.VERSION.INCREMENTAL", props.incremental, defaults.incremental) {
                    props = props.copy(incremental = it)
                }
                BuildPropField("Build.VERSION.PREVIEW_SDK_INT", props.previewSdkInt, defaults.previewSdkInt,
                    isNonNegativeInt = true) {
                    props = props.copy(previewSdkInt = it)
                }
                BuildPropField("Build.VERSION.SECURITY_PATCH", props.securityPatch, defaults.securityPatch) {
                    props = props.copy(securityPatch = it)
                }
                BuildPropField("Build.VERSION.MEDIA_PERFORMANCE_CLASS", props.mediaPerformanceClass,
                    defaults.mediaPerformanceClass, isNonNegativeInt = true) {
                    props = props.copy(mediaPerformanceClass = it)
                }
                BuildPropField("Build.VERSION.RELEASE_OR_CODENAME", props.releaseOrCodename,
                    defaults.releaseOrCodename) {
                    props = props.copy(releaseOrCodename = it)
                }
                BuildPropField("Build.VERSION.RELEASE_OR_PREVIEW_DISPLAY", props.releaseOrPreviewDisplay,
                    defaults.releaseOrPreviewDisplay) {
                    props = props.copy(releaseOrPreviewDisplay = it)
                }
                BuildPropField("Build.VERSION.SDK_INT_FULL", props.sdkIntFull, defaults.sdkIntFull,
                    isNonNegativeInt = true) {
                    props = props.copy(sdkIntFull = it)
                }
                Text("Graphics driver properties stay with this device so Android loads its installed EGL and Vulkan drivers.")
                BuildPropField("ro.hardware.egl", props.hardwareEgl, defaults.hardwareEgl, isReadOnly = true) {
                    props = props.copy(hardwareEgl = it)
                }
                BuildPropField("ro.hardware.vulkan", props.hardwareVulkan, defaults.hardwareVulkan, isReadOnly = true) {
                    props = props.copy(hardwareVulkan = it)
                }
                BuildPropField("ro.hardware.gralloc", props.hardwareGralloc, defaults.hardwareGralloc, isReadOnly = true) {
                    props = props.copy(hardwareGralloc = it)
                }
                BuildPropField("ro.boot.hardware", props.bootHardware, defaults.bootHardware) {
                    props = props.copy(bootHardware = it)
                }
                BuildPropField("Serial number", props.serial, defaults.serial) {
                    props = props.copy(serial = it)
                }
                BuildPropField("Build.STRONGBOX_MANUFACTURER", props.strongboxManufacturer,
                    defaults.strongboxManufacturer) {
                    props = props.copy(strongboxManufacturer = it)
                }
                BuildPropField("Build.STRONGBOX_MODEL", props.strongboxModel, defaults.strongboxModel) {
                    props = props.copy(strongboxModel = it)
                }
                Text("Explicit product-partition overrides · blank inherits Device, Product, or Model above")
                BuildPropField("ro.product.system.device", props.productSystemDevice, defaults.productSystemDevice) {
                    props = props.copy(productSystemDevice = it)
                }
                BuildPropField("ro.product.system.name", props.productSystemName, defaults.productSystemName) {
                    props = props.copy(productSystemName = it)
                }
                BuildPropField("ro.product.system_ext.device", props.productSystemExtDevice, defaults.productSystemExtDevice) {
                    props = props.copy(productSystemExtDevice = it)
                }
                BuildPropField("ro.product.system_ext.name", props.productSystemExtName, defaults.productSystemExtName) {
                    props = props.copy(productSystemExtName = it)
                }
                BuildPropField("ro.product.product.device", props.productProductDevice, defaults.productProductDevice) {
                    props = props.copy(productProductDevice = it)
                }
                BuildPropField("ro.product.product.name", props.productProductName, defaults.productProductName) {
                    props = props.copy(productProductName = it)
                }
                BuildPropField("ro.product.vendor.device", props.productVendorDevice, defaults.productVendorDevice) {
                    props = props.copy(productVendorDevice = it)
                }
                BuildPropField("ro.product.vendor.name", props.productVendorName, defaults.productVendorName) {
                    props = props.copy(productVendorName = it)
                }
                BuildPropField("ro.product.odm.device", props.productOdmDevice, defaults.productOdmDevice) {
                    props = props.copy(productOdmDevice = it)
                }
                BuildPropField("ro.product.odm.name", props.productOdmName, defaults.productOdmName) {
                    props = props.copy(productOdmName = it)
                }
                BuildPropField("ro.product.system_dlkm.device", props.productSystemDlkmDevice,
                    defaults.productSystemDlkmDevice) {
                    props = props.copy(productSystemDlkmDevice = it)
                }
                BuildPropField("ro.product.system_dlkm.model", sharedProductModel,
                    defaults.model, isReadOnly = true) {}
                BuildPropField("ro.product.system_dlkm.name", props.productSystemDlkmName,
                    defaults.productSystemDlkmName) {
                    props = props.copy(productSystemDlkmName = it)
                }
                BuildPropField("ro.product.vendor_dlkm.device", props.productVendorDlkmDevice,
                    defaults.productVendorDlkmDevice) {
                    props = props.copy(productVendorDlkmDevice = it)
                }
                BuildPropField("ro.product.vendor_dlkm.model", sharedProductModel,
                    defaults.model, isReadOnly = true) {}
                BuildPropField("ro.product.vendor_dlkm.name", props.productVendorDlkmName,
                    defaults.productVendorDlkmName) {
                    props = props.copy(productVendorDlkmName = it)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { props = CloneBuildProps() }) { Text("Reset") }
                    TextButton(onClick = { props = defaults }) { Text("Set all to device values") }
                }
                if (!valid) {
                    Text(
                        "Values must be printable ASCII and no longer than 91 characters. Time must be a non-negative millisecond value, SDK int must be positive, preview/media/SDK full values must be non-negative integers, and fingerprints cannot contain spaces.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onSave(normalized) }, enabled = valid) { Text("Save") }
            }
        }
    }

    if (showProfiles) {
        CloneBuildProfilePicker(
            profiles = matchingProfiles,
            targetSdkInt = targetSdkInt,
            onDismiss = { showProfiles = false },
            onSelect = { profile ->
                val selectedProps = profile.props.withDefaults(defaults, includePartitionIdentity = false)
                props = selectedProps.copy(
                    // A shared profile must not reuse one serial across separate selections.
                    serial = UUID.randomUUID().toString().replace("-", "").take(16).uppercase()
                )
                showProfiles = false
            }
        )
    }

}

@Composable
private fun CloneBuildProfilePicker(
    profiles: List<CloneBuildProfile>,
    targetSdkInt: Int?,
    onDismiss: () -> Unit,
    onSelect: (CloneBuildProfile) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a phone profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Only profiles matching this phone's Android version are shown. You can edit the values before saving.")
                Text(
                    "${profiles.size} profiles for API ${targetSdkInt ?: "unknown"}. Unknown radio, bootloader, host, OS, and StrongBox values use this device's reported values when available. A fresh serial is generated each time you select a profile. Most build IDs are test fixtures; the Nubia Z17 stock profile includes best-fit system-field estimates.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (profiles.isEmpty()) {
                    Text(
                        "No phone profiles are available for this Android version yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(
                        modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        profiles.forEach { profile ->
                            TextButton(
                                onClick = { onSelect(profile) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(profile.name)
                                    Text(
                                        profile.summary,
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
private fun BuildPropField(
    label: String,
    value: String,
    defaultValue: String,
    isTime: Boolean = false,
    isSdkInt: Boolean = false,
    isNonNegativeInt: Boolean = false,
    isReadOnly: Boolean = false,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.take(92)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = if (defaultValue.isNotEmpty()) ({ Text(defaultValue) }) else null,
        readOnly = isReadOnly,
        singleLine = true,
        keyboardOptions = if (isTime || isSdkInt || isNonNegativeInt) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        isError = (isTime && value.isNotBlank() && value.toLongOrNull()?.let { it >= 0 } != true) ||
                (isSdkInt && value.isNotBlank() && value.toIntOrNull()?.let { it > 0 } != true) ||
                (isNonNegativeInt && value.isNotBlank() && value.toIntOrNull()?.let { it >= 0 } != true)
    )
}
