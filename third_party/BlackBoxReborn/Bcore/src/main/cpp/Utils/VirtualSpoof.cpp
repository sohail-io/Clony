#include <sys/system_properties.h>
#include <cstring>
#include <cstdlib>
#include <atomic>
#include <limits>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>
#include <pthread.h>
#include <sys/auxv.h>
#include <asm/hwcap.h>
#include "./xdl.h"
#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include "Dobby/dobby.h"


#define LOG_TAG "VirtualSpoof"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

static const char DEFAULT_BUILD_FINGERPRINT[] =
        "google/oriole/oriole:12/SP1A.210812.015/7679548:user/release-keys";
static char build_fingerprint[PROP_VALUE_MAX] =
        "google/oriole/oriole:12/SP1A.210812.015/7679548:user/release-keys";
static pthread_mutex_t build_fingerprint_mutex = PTHREAD_MUTEX_INITIALIZER;
static char device_model[PROP_VALUE_MAX] = "Pixel 6";
static pthread_mutex_t device_model_mutex = PTHREAD_MUTEX_INITIALIZER;
static std::unordered_map<std::string, std::string> custom_build_props;
static std::mutex custom_build_props_mutex;
static std::atomic<bool> hide_cpu_gpu_info(false);
static std::atomic<bool> hide_sim_operator_info(false);
static std::mutex sim_operator_identity_mutex;
static std::unordered_map<std::string, std::string> sim_operator_identity_properties;
static std::atomic<bool> gl_get_string_hook_installed(false);
static const unsigned char* (*orig_gl_get_string)(unsigned int name) = nullptr;
static std::atomic<bool> mask_unsupported_sme_features(false);
static std::atomic<bool> mask_unsupported_sve_features(false);
static std::atomic<bool> getauxval_hook_installed(false);
static unsigned long (*orig_getauxval)(unsigned long type) = nullptr;
static std::mutex getauxval_hook_mutex;

// Linux arm64 HWCAP2 bits for SME and its extensions. Android emulator images
// can advertise these bits even when the virtual CPU traps SME instructions.
#if defined(__aarch64__)
static constexpr unsigned long kHwcapSveMask = 1UL << 22;
static constexpr unsigned long kHwcap2SveMask = (0x3fUL << 1) | (0xfUL << 9)
        | (1UL << 33) | (1UL << 36) | (1UL << 45);
static constexpr unsigned long kHwcap2SmeMask =
        (0xffUL << 23) | (0x3fUL << 37) | (0x3fUL << 57);
#else
static constexpr unsigned long kHwcapSveMask = 0;
static constexpr unsigned long kHwcap2SveMask = 0;
// SME is an AArch64-only feature and the 32-bit build cannot represent HWCAP2's
// upper feature bits in unsigned long.
static constexpr unsigned long kHwcap2SmeMask = 0;
#endif

static unsigned long my_getauxval(unsigned long type) {
    if (orig_getauxval == nullptr) return 0;
    unsigned long value = orig_getauxval(type);
    if (type == AT_HWCAP && mask_unsupported_sve_features.load()) {
        unsigned long filtered = value & ~kHwcapSveMask;
        if (filtered != value) {
            LOGD("API35 CPU capability guard: getauxval(AT_HWCAP) raw=0x%lx filtered=0x%lx",
                 value, filtered);
        }
        return filtered;
    }
    if (type == AT_HWCAP2
            && (mask_unsupported_sme_features.load() || mask_unsupported_sve_features.load())) {
        unsigned long mask = 0;
        if (mask_unsupported_sme_features.load()) mask |= kHwcap2SmeMask;
        if (mask_unsupported_sve_features.load()) mask |= kHwcap2SveMask;
        unsigned long filtered = value & ~mask;
        if (filtered != value) {
            LOGD("API35 CPU capability guard: getauxval(AT_HWCAP2) raw=0x%lx filtered=0x%lx",
                 value, filtered);
        }
        return filtered;
    }
    return value;
}

static bool install_getauxval_hook() {
#if defined(__aarch64__)
    std::lock_guard<std::mutex> lock(getauxval_hook_mutex);
    if (getauxval_hook_installed.load()) return true;
    void* target = DobbySymbolResolver("libc.so", "getauxval");
    if (target == nullptr) {
        LOGD("API35 CPU capability guard: libc getauxval symbol unavailable");
        return false;
    }
    if (DobbyHook(target, reinterpret_cast<void*>(my_getauxval),
                  reinterpret_cast<void**>(&orig_getauxval)) != 0
            || orig_getauxval == nullptr) {
        LOGD("API35 CPU capability guard: getauxval hook failed");
        return false;
    }
    getauxval_hook_installed.store(true);
    LOGD("API35 CPU capability guard: getauxval hook installed");
    return true;
#else
    return false;
#endif
}

static bool is_cpu_gpu_identity_property(const char *name) {
    if (name == nullptr) return false;
    return strcmp(name, "ro.hardware") == 0
            || strcmp(name, "ro.boot.hardware") == 0
            || strcmp(name, "ro.product.board") == 0
            // Keep graphics driver selectors host-provided so Android can load its installed drivers.
            || strcmp(name, "ro.gfx.driver.0") == 0
            || strncmp(name, "ro.soc.", 7) == 0
            || strncmp(name, "ro.vendor.soc.", 14) == 0;
}

static bool is_sim_operator_identity_property(const char *name) {
    if (name == nullptr) return false;
    const char *identityProperties[] = {
            "gsm.operator.alpha", "gsm.operator.numeric", "gsm.operator.iso-country",
            "gsm.sim.operator.alpha", "gsm.sim.operator.numeric", "gsm.sim.operator.iso-country",
            "ril.operator.alpha", "ril.operator.numeric", "ril.operator.iso-country",
            nullptr
    };
    for (int index = 0; identityProperties[index] != nullptr; index++) {
        size_t prefixLength = strlen(identityProperties[index]);
        if (strncmp(name, identityProperties[index], prefixLength) == 0) return true;
    }
    return false;
}

static bool property_index(const char *name, const std::string &baseName, int *slotIndex) {
    if (name == nullptr) return false;
    size_t baseLength = baseName.size();
    if (strncmp(name, baseName.c_str(), baseLength) != 0) return false;
    if (name[baseLength] == '\0') {
        if (slotIndex != nullptr) *slotIndex = -1;
        return true;
    }
    if (name[baseLength] != '.') return false;
    const char *suffix = name + baseLength + 1;
    if (*suffix == '\0') return false;
    int parsedIndex = 0;
    for (; *suffix != '\0'; ++suffix) {
        if (*suffix < '0' || *suffix > '9') return false;
        if (parsedIndex < 1000) parsedIndex = parsedIndex * 10 + (*suffix - '0');
    }
    if (slotIndex != nullptr) *slotIndex = parsedIndex;
    return true;
}

static bool property_value_for_name(
        const char *name, const std::string &baseName, const std::string &slots,
        std::string *value) {
    int index = -1;
    if (!property_index(name, baseName, &index)) return false;
    if (index < 0) {
        *value = slots;
        return true;
    }
    size_t start = 0;
    for (int slot = 0; slot < index; ++slot) {
        size_t separator = slots.find(',', start);
        if (separator == std::string::npos) {
            value->clear();
            return true;
        }
        start = separator + 1;
    }
    size_t end = slots.find(',', start);
    *value = slots.substr(start, end == std::string::npos ? std::string::npos : end - start);
    return true;
}

static std::string repeat_property_for_slots(const std::string &value, int phoneCount) {
    int slots = phoneCount < 1 ? 1 : (phoneCount > 4 ? 4 : phoneCount);
    std::string result;
    for (int slot = 0; slot < slots; ++slot) {
        if (slot > 0) result.append(",");
        result.append(value);
    }
    return result;
}

static bool copy_sim_operator_property(const char *name, char *value) {
    if (name == nullptr || value == nullptr) return false;
    std::lock_guard<std::mutex> lock(sim_operator_identity_mutex);
    for (const auto &entry : sim_operator_identity_properties) {
        std::string resolvedValue;
        if (!property_value_for_name(name, entry.first, entry.second, &resolvedValue)) continue;
        size_t length = resolvedValue.size();
        if (length >= PROP_VALUE_MAX) length = PROP_VALUE_MAX - 1;
        memcpy(value, resolvedValue.data(), length);
        value[length] = '\0';
        return true;
    }
    return false;
}

static bool find_sim_operator_property(const char *name, std::string *value) {
    if (name == nullptr || value == nullptr) return false;
    std::lock_guard<std::mutex> lock(sim_operator_identity_mutex);
    for (const auto &entry : sim_operator_identity_properties) {
        if (property_value_for_name(name, entry.first, entry.second, value)) return true;
    }
    return false;
}

static const unsigned char* my_gl_get_string(unsigned int name) {
    if (hide_cpu_gpu_info.load()) {
        static const unsigned char genericVendor[] = "Generic";
        static const unsigned char genericRenderer[] = "OpenGL ES Renderer";
        if (name == 0x1F00) return genericVendor;   // GL_VENDOR
        if (name == 0x1F01) return genericRenderer; // GL_RENDERER
    }
    return orig_gl_get_string == nullptr ? nullptr : orig_gl_get_string(name);
}

static void install_gl_get_string_hook() {
    if (gl_get_string_hook_installed.load()) return;
    void *handle = dlopen("libGLESv2.so", RTLD_NOW);
    if (handle == nullptr) return;
    void *target = dlsym(handle, "glGetString");
    if (target != nullptr && DobbyHook(target, (void*) my_gl_get_string,
                                       (void**) &orig_gl_get_string) == 0) {
        gl_get_string_hook_installed.store(true);
        LOGD("Generic OpenGL vendor/renderer hook installed");
    }
}

struct SpoofedProp {
    const char* key;
    const char* value;
};

SpoofedProp spoofed_props[] = {
        {"ro.product.model", "Pixel 6"},
        {"ro.product.brand", "google"},
        {"ro.product.manufacturer", "Google"},
        {"ro.product.device", "oriole"},
        {"ro.build.version.release", "12"},
        {"ro.build.version.security_patch", "2022-01-05"},
        {"ro.serialno", "1A2B3C4D5E6F"},
        {"ro.hardware", "qcom"},
        {"ro.boot.hardware", "qcom"},
        {"ro.product.board", "lahaina"},
        {"ro.product.cpu.abi", "arm64-v8a"},
        {"ro.build.type", "user"},
        {"ro.build.tags", "release-keys"},
        {"ro.kernel.qemu", "0"},
        {"ro.kernel.android.qemud", ""},
        {"ro.boot.qemu", "0"},
    {nullptr, nullptr} 
};


static int (*orig_system_property_get)(const char *name, char *value) = nullptr;
static int (*orig_system_property_read)(const prop_info *info, char *name, char *value) = nullptr;
typedef void (*SystemPropertyReadCallback)(void *cookie, const char *name,
                                           const char *value, uint32_t serial);
static void (*orig_system_property_read_callback)(
        const prop_info *info, SystemPropertyReadCallback callback, void *cookie) = nullptr;

static size_t copy_build_fingerprint(char *value) {
    pthread_mutex_lock(&build_fingerprint_mutex);
    size_t length = strnlen(build_fingerprint, PROP_VALUE_MAX - 1);
    memcpy(value, build_fingerprint, length);
    value[length] = '\0';
    pthread_mutex_unlock(&build_fingerprint_mutex);
    return length;
}

static size_t copy_device_model(char *value) {
    pthread_mutex_lock(&device_model_mutex);
    size_t length = strnlen(device_model, PROP_VALUE_MAX - 1);
    memcpy(value, device_model, length);
    value[length] = '\0';
    pthread_mutex_unlock(&device_model_mutex);
    return length;
}

static bool copy_custom_build_prop(const char *name, char *value) {
    if (name == nullptr || value == nullptr) return false;
    std::lock_guard<std::mutex> lock(custom_build_props_mutex);
    auto entry = custom_build_props.find(name);
    if (entry == custom_build_props.end()) return false;
    size_t length = entry->second.size();
    memcpy(value, entry->second.c_str(), length);
    value[length] = '\0';
    return true;
}

static const char *product_model_properties[] = {
        "ro.product.model",
        "ro.product.system.model",
        "ro.product.vendor.model",
        "ro.product.odm.model",
        "ro.product.product.model",
        "ro.product.system_ext.model",
        "ro.product.bootimage.model",
        "ro.product.system_dlkm.model",
        "ro.product.vendor_dlkm.model",
        "ro.product.odm_dlkm.model",
        nullptr
};

static const char *product_partitions[] = {
        "system", "system_ext", "product", "vendor", "odm", "bootimage",
        "system_dlkm", "vendor_dlkm", "odm_dlkm", nullptr
};

static const char *explicit_product_partition_properties[] = {
        "ro.product.system.device", "ro.product.system.name",
        "ro.product.system_ext.device", "ro.product.system_ext.name",
        "ro.product.product.device", "ro.product.product.name",
        "ro.product.vendor.device", "ro.product.vendor.name",
        "ro.product.odm.device", "ro.product.odm.name",
        "ro.product.system_dlkm.device", "ro.product.system_dlkm.model",
        "ro.product.system_dlkm.name", "ro.product.vendor_dlkm.device",
        "ro.product.vendor_dlkm.model", "ro.product.vendor_dlkm.name",
        nullptr
};

static bool is_explicit_product_partition_property(const char *name) {
    if (name == nullptr) return false;
    for (int index = 0; explicit_product_partition_properties[index] != nullptr; index++) {
        if (strcmp(name, explicit_product_partition_properties[index]) == 0) return true;
    }
    return false;
}

static void add_product_partition_properties(
        std::unordered_map<std::string, std::string> *properties,
        const char *suffix, const std::string &value) {
    if (properties == nullptr || suffix == nullptr || value.empty()) return;
    for (int index = 0; product_partitions[index] != nullptr; index++) {
        (*properties)[std::string("ro.product.") + product_partitions[index] + "." + suffix] = value;
    }
}

static void add_build_partition_properties(
        std::unordered_map<std::string, std::string> *properties,
        const char *suffix, const std::string &value) {
    if (properties == nullptr || suffix == nullptr || value.empty()) return;
    for (int index = 0; product_partitions[index] != nullptr; index++) {
        (*properties)[std::string("ro.") + product_partitions[index] + ".build." + suffix] = value;
    }
}

static bool is_product_model_property(const char *name) {
    if (name == nullptr) return false;
    for (int index = 0; product_model_properties[index] != nullptr; index++) {
        if (strcmp(name, product_model_properties[index]) == 0) return true;
    }
    return false;
}

static void add_product_model_properties(
        std::unordered_map<std::string, std::string> *properties, const std::string &model) {
    if (properties == nullptr || model.empty()) return;
    for (int index = 0; product_model_properties[index] != nullptr; index++) {
        (*properties)[product_model_properties[index]] = model;
    }
}

static const char *system_property_for_build_prop(const char *name) {
    if (is_explicit_product_partition_property(name)) return name;
    if (strcmp(name, "deviceName") == 0) return "ro.product.marketname";
    if (strcmp(name, "manufacturer") == 0) return "ro.product.manufacturer";
    if (strcmp(name, "brand") == 0) return "ro.product.brand";
    if (strcmp(name, "model") == 0) return "ro.product.model";
    if (strcmp(name, "product") == 0) return "ro.product.name";
    if (strcmp(name, "device") == 0) return "ro.product.device";
    if (strcmp(name, "hardware") == 0) return "ro.hardware";
    if (strcmp(name, "board") == 0) return "ro.product.board";
    if (strcmp(name, "radio") == 0) return "gsm.version.baseband";
    if (strcmp(name, "bootloader") == 0) return "ro.bootloader";
    if (strcmp(name, "fingerprint") == 0) return "ro.build.fingerprint";
    if (strcmp(name, "build") == 0) return "ro.build.id";
    if (strcmp(name, "host") == 0) return "ro.build.host";
    if (strcmp(name, "time") == 0) return "ro.build.date.utc";
    if (strcmp(name, "release") == 0) return "ro.build.version.release";
    if (strcmp(name, "sdkInt") == 0) return "ro.build.version.sdk";
    if (strcmp(name, "display") == 0) return "ro.build.display.id";
    if (strcmp(name, "tags") == 0) return "ro.build.tags";
    if (strcmp(name, "type") == 0) return "ro.build.type";
    if (strcmp(name, "user") == 0) return "ro.build.user";
    if (strcmp(name, "sku") == 0) return "ro.boot.hardware.sku";
    if (strcmp(name, "odmSku") == 0) return "ro.boot.product.hardware.sku";
    if (strcmp(name, "socManufacturer") == 0) return "ro.soc.manufacturer";
    if (strcmp(name, "socModel") == 0) return "ro.soc.model";
    if (strcmp(name, "supportedAbis") == 0) return "ro.product.cpu.abilist";
    if (strcmp(name, "supported32BitAbis") == 0) return "ro.product.cpu.abilist32";
    if (strcmp(name, "supported64BitAbis") == 0) return "ro.product.cpu.abilist64";
    if (strcmp(name, "baseOs") == 0) return "ro.build.version.base_os";
    if (strcmp(name, "codename") == 0) return "ro.build.version.codename";
    if (strcmp(name, "incremental") == 0) return "ro.build.version.incremental";
    if (strcmp(name, "previewSdkInt") == 0) return "ro.build.version.preview_sdk";
    if (strcmp(name, "securityPatch") == 0) return "ro.build.version.security_patch";
    if (strcmp(name, "mediaPerformanceClass") == 0) return "ro.odm.build.media_performance_class";
    if (strcmp(name, "releaseOrCodename") == 0) return "ro.build.version.release_or_codename";
    if (strcmp(name, "releaseOrPreviewDisplay") == 0) return "ro.build.version.release_or_preview_display";
    if (strcmp(name, "hardwareEgl") == 0) return "ro.hardware.egl";
    if (strcmp(name, "hardwareVulkan") == 0) return "ro.hardware.vulkan";
    if (strcmp(name, "hardwareGralloc") == 0) return "ro.hardware.gralloc";
    if (strcmp(name, "bootHardware") == 0) return "ro.boot.hardware";
    if (strcmp(name, "serial") == 0) return "ro.serialno";
    if (strcmp(name, "strongboxManufacturer") == 0) return "ro.strongbox.manufacturer";
    if (strcmp(name, "strongboxModel") == 0) return "ro.strongbox.model";
    return nullptr;
}

static const char *build_field_for_build_prop(const char *name) {
    if (strcmp(name, "manufacturer") == 0) return "MANUFACTURER";
    if (strcmp(name, "brand") == 0) return "BRAND";
    if (strcmp(name, "model") == 0 || strcmp(name, "deviceName") == 0) return "MODEL";
    if (strcmp(name, "product") == 0) return "PRODUCT";
    if (strcmp(name, "device") == 0) return "DEVICE";
    if (strcmp(name, "hardware") == 0) return "HARDWARE";
    if (strcmp(name, "board") == 0) return "BOARD";
    if (strcmp(name, "bootloader") == 0) return "BOOTLOADER";
    if (strcmp(name, "fingerprint") == 0) return "FINGERPRINT";
    if (strcmp(name, "build") == 0) return "ID";
    if (strcmp(name, "host") == 0) return "HOST";
    if (strcmp(name, "display") == 0) return "DISPLAY";
    if (strcmp(name, "tags") == 0) return "TAGS";
    if (strcmp(name, "type") == 0) return "TYPE";
    if (strcmp(name, "user") == 0) return "USER";
    if (strcmp(name, "sku") == 0) return "SKU";
    if (strcmp(name, "odmSku") == 0) return "ODM_SKU";
    if (strcmp(name, "socManufacturer") == 0) return "SOC_MANUFACTURER";
    if (strcmp(name, "socModel") == 0) return "SOC_MODEL";
    if (strcmp(name, "serial") == 0) return "SERIAL";
    if (strcmp(name, "strongboxManufacturer") == 0) return "STRONGBOX_MANUFACTURER";
    if (strcmp(name, "strongboxModel") == 0) return "STRONGBOX_MODEL";
    return nullptr;
}

static bool set_build_string_field(JNIEnv *env, jclass buildClass,
                                   const char *fieldName, const char *value,
                                   bool required = true) {
    if (fieldName == nullptr || value == nullptr) return true;
    jfieldID field = env->GetStaticFieldID(buildClass, fieldName, "Ljava/lang/String;");
    if (field == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return !required;
    }
    jstring stringValue = env->NewStringUTF(value);
    if (stringValue == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return false;
    }
    env->SetStaticObjectField(buildClass, field, stringValue);
    bool success = !env->ExceptionCheck();
    if (!success) env->ExceptionClear();
    env->DeleteLocalRef(stringValue);
    return success;
}

static bool set_build_string_array_field(JNIEnv *env, jclass buildClass,
                                         const char *fieldName, const std::string &value) {
    if (fieldName == nullptr) return true;
    jfieldID field = env->GetStaticFieldID(buildClass, fieldName, "[Ljava/lang/String;");
    if (field == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return false;
    }
    jclass stringClass = env->FindClass("java/lang/String");
    if (stringClass == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return false;
    }
    std::vector<std::string> entries;
    size_t start = 0;
    while (start <= value.size()) {
        size_t separator = value.find(',', start);
        std::string entry = value.substr(start, separator == std::string::npos
                ? std::string::npos : separator - start);
        if (!entry.empty()) entries.push_back(entry);
        if (separator == std::string::npos) break;
        start = separator + 1;
    }
    jobjectArray array = env->NewObjectArray(static_cast<jsize>(entries.size()), stringClass, nullptr);
    if (array == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(stringClass);
        return false;
    }
    bool success = true;
    for (size_t index = 0; index < entries.size(); ++index) {
        jstring entry = env->NewStringUTF(entries[index].c_str());
        if (entry == nullptr || env->ExceptionCheck()) {
            if (env->ExceptionCheck()) env->ExceptionClear();
            success = false;
            break;
        }
        env->SetObjectArrayElement(array, static_cast<jsize>(index), entry);
        env->DeleteLocalRef(entry);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            success = false;
            break;
        }
    }
    if (success) {
        env->SetStaticObjectField(buildClass, field, array);
        success = !env->ExceptionCheck();
        if (!success) env->ExceptionClear();
    }
    env->DeleteLocalRef(array);
    env->DeleteLocalRef(stringClass);
    return success;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_niunaijun_blackbox_core_NativeCore_setHideCpuGpuInfo(
        JNIEnv *env, jclass, jboolean hide) {
    bool enabled = hide == JNI_TRUE;
    hide_cpu_gpu_info.store(enabled);
    if (!enabled) return JNI_TRUE;

    jclass buildClass = env->FindClass("android/os/Build");
    if (buildClass == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return JNI_FALSE;
    }
    bool success = set_build_string_field(env, buildClass, "HARDWARE", "unknown");
    success = set_build_string_field(env, buildClass, "BOARD", "unknown") && success;
    // SOC_* were added in Android 12. Missing fields on older releases are expected.
    set_build_string_field(env, buildClass, "SOC_MANUFACTURER", "unknown");
    set_build_string_field(env, buildClass, "SOC_MODEL", "unknown");
    env->DeleteLocalRef(buildClass);
    install_gl_get_string_hook();
    return success ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_niunaijun_blackbox_core_NativeCore_maskUnsupportedSmeCpuFeatures(
        JNIEnv *, jclass, jboolean enabled) {
    bool shouldMask = enabled == JNI_TRUE;
    if (!shouldMask) {
        mask_unsupported_sme_features.store(false);
        return JNI_TRUE;
    }
    if (!install_getauxval_hook()) return JNI_FALSE;

    unsigned long raw = orig_getauxval(AT_HWCAP2);
    unsigned long filtered = raw & ~kHwcap2SmeMask;
    mask_unsupported_sme_features.store(true);
    LOGD("API35 CPU capability guard enabled raw_HWCAP2=0x%lx filtered_HWCAP2=0x%lx sme_bits=0x%lx",
         raw, filtered, raw & kHwcap2SmeMask);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_niunaijun_blackbox_core_NativeCore_maskUnsupportedSveCpuFeatures(
        JNIEnv *, jclass, jboolean enabled) {
    bool shouldMask = enabled == JNI_TRUE;
    if (!shouldMask) {
        mask_unsupported_sve_features.store(false);
        return JNI_TRUE;
    }
    if (!install_getauxval_hook()) return JNI_FALSE;

    unsigned long rawHwcap = orig_getauxval(AT_HWCAP);
    unsigned long rawHwcap2 = orig_getauxval(AT_HWCAP2);
    mask_unsupported_sve_features.store(true);
    LOGD("API35 CPU capability guard: SVE mask enabled raw_HWCAP=0x%lx filtered_HWCAP=0x%lx"
         " raw_HWCAP2=0x%lx filtered_HWCAP2=0x%lx sve_bits=0x%lx sve2_bits=0x%lx",
         rawHwcap, rawHwcap & ~kHwcapSveMask, rawHwcap2,
         rawHwcap2 & ~kHwcap2SveMask, rawHwcap & kHwcapSveMask,
         rawHwcap2 & kHwcap2SveMask);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_niunaijun_blackbox_core_NativeCore_setHideSimOperatorInfo(
        JNIEnv *, jclass, jboolean hide) {
    hide_sim_operator_info.store(hide == JNI_TRUE);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_niunaijun_blackbox_core_NativeCore_setSimOperatorIdentity(
        JNIEnv *env, jclass, jboolean enabled, jint phoneCount, jstring carrierName,
        jstring countryIso, jstring operatorCode) {
    std::string carrier;
    std::string country;
    std::string operatorNumeric;
    const char *carrierChars = carrierName == nullptr ? nullptr : env->GetStringUTFChars(carrierName, nullptr);
    const char *countryChars = countryIso == nullptr ? nullptr : env->GetStringUTFChars(countryIso, nullptr);
    const char *operatorChars = operatorCode == nullptr ? nullptr : env->GetStringUTFChars(operatorCode, nullptr);
    if ((carrierName != nullptr && carrierChars == nullptr)
            || (countryIso != nullptr && countryChars == nullptr)
            || (operatorCode != nullptr && operatorChars == nullptr)) {
        if (carrierChars != nullptr) env->ReleaseStringUTFChars(carrierName, carrierChars);
        if (countryChars != nullptr) env->ReleaseStringUTFChars(countryIso, countryChars);
        if (operatorChars != nullptr) env->ReleaseStringUTFChars(operatorCode, operatorChars);
        return JNI_FALSE;
    }
    if (carrierChars != nullptr) carrier.assign(carrierChars);
    if (countryChars != nullptr) country.assign(countryChars);
    if (operatorChars != nullptr) operatorNumeric.assign(operatorChars);
    if (carrierChars != nullptr) env->ReleaseStringUTFChars(carrierName, carrierChars);
    if (countryChars != nullptr) env->ReleaseStringUTFChars(countryIso, countryChars);
    if (operatorChars != nullptr) env->ReleaseStringUTFChars(operatorCode, operatorChars);

    bool validCountry = country.size() == 2
            && ((country[0] >= 'a' && country[0] <= 'z') || (country[0] >= 'A' && country[0] <= 'Z'))
            && ((country[1] >= 'a' && country[1] <= 'z') || (country[1] >= 'A' && country[1] <= 'Z'));
    bool hasCarrier = !carrier.empty() || !operatorNumeric.empty();
    bool validOperator = operatorNumeric.size() >= 5 && operatorNumeric.size() <= 6;
    for (char digit : operatorNumeric) {
        if (digit < '0' || digit > '9') validOperator = false;
    }
    bool valid = enabled != JNI_TRUE || (validCountry
            && (hasCarrier ? (!carrier.empty() && validOperator && carrier.find(',') == std::string::npos)
                           : operatorNumeric.empty()));
    if (!valid) return JNI_FALSE;

    std::unordered_map<std::string, std::string> nextProperties;
    if (enabled == JNI_TRUE) {
        std::string normalizedCountry = country;
        for (char &character : normalizedCountry) {
            if (character >= 'A' && character <= 'Z') character = static_cast<char>(character - 'A' + 'a');
        }
        nextProperties["gsm.sim.operator.iso-country"] = repeat_property_for_slots(normalizedCountry, phoneCount);
        nextProperties["gsm.operator.iso-country"] = repeat_property_for_slots(normalizedCountry, phoneCount);
        nextProperties["ril.operator.iso-country"] = repeat_property_for_slots(normalizedCountry, phoneCount);
        if (hasCarrier) {
            nextProperties["gsm.sim.operator.alpha"] = repeat_property_for_slots(carrier, phoneCount);
            nextProperties["gsm.operator.alpha"] = repeat_property_for_slots(carrier, phoneCount);
            nextProperties["ril.operator.alpha"] = repeat_property_for_slots(carrier, phoneCount);
            nextProperties["gsm.sim.operator.numeric"] = repeat_property_for_slots(operatorNumeric, phoneCount);
            nextProperties["gsm.operator.numeric"] = repeat_property_for_slots(operatorNumeric, phoneCount);
            nextProperties["ril.operator.numeric"] = repeat_property_for_slots(operatorNumeric, phoneCount);
            nextProperties["gsm.sim.state"] = repeat_property_for_slots("READY", phoneCount);
        } else {
            nextProperties["gsm.sim.operator.alpha"] = "";
            nextProperties["gsm.operator.alpha"] = "";
            nextProperties["ril.operator.alpha"] = "";
            nextProperties["gsm.sim.operator.numeric"] = "";
            nextProperties["gsm.operator.numeric"] = "";
            nextProperties["ril.operator.numeric"] = "";
        }
    }
    {
        std::lock_guard<std::mutex> lock(sim_operator_identity_mutex);
        sim_operator_identity_properties.swap(nextProperties);
    }
    return JNI_TRUE;
}

static bool set_version_string_field(JNIEnv *env, jclass versionClass,
                                     const char *fieldName, const char *value,
                                     bool required = true) {
    if (fieldName == nullptr || value == nullptr) return true;
    jfieldID field = env->GetStaticFieldID(versionClass, fieldName, "Ljava/lang/String;");
    if (field == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return !required;
    }
    jstring stringValue = env->NewStringUTF(value);
    if (stringValue == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return false;
    }
    env->SetStaticObjectField(versionClass, field, stringValue);
    bool success = !env->ExceptionCheck();
    if (!success) env->ExceptionClear();
    env->DeleteLocalRef(stringValue);
    return success;
}

static bool set_version_int_field(JNIEnv *env, jclass versionClass,
                                  const char *fieldName, jint value, bool required = true) {
    if (fieldName == nullptr) return true;
    jfieldID field = env->GetStaticFieldID(versionClass, fieldName, "I");
    if (field == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return !required;
    }
    env->SetStaticIntField(versionClass, field, value);
    bool success = !env->ExceptionCheck();
    if (!success) env->ExceptionClear();
    return success;
}

int my_system_property_get(const char *name, char *value) {
    if (copy_sim_operator_property(name, value)) {
        return static_cast<int>(strlen(value));
    }
    if (hide_sim_operator_info.load() && is_sim_operator_identity_property(name)) {
        value[0] = '\0';
        return 0;
    }
    if (hide_cpu_gpu_info.load() && is_cpu_gpu_identity_property(name)) {
        strcpy(value, "unknown");
        return 7;
    }
    if (copy_custom_build_prop(name, value)) {
        LOGD("[build props] %s overridden", name);
        return static_cast<int>(strlen(value));
    }
    if (strcmp(name, "ro.build.fingerprint") == 0) {
        size_t length = copy_build_fingerprint(value);
        LOGD("[spoof] %s overridden", name);
        return static_cast<int>(length);
    }
    if (is_product_model_property(name)) {
        size_t length = copy_device_model(value);
        LOGD("[spoof] %s overridden", name);
        return static_cast<int>(length);
    }

    for (int i = 0; spoofed_props[i].key != nullptr; ++i) {
        if (strcmp(name, spoofed_props[i].key) == 0) {
            strcpy(value, spoofed_props[i].value);
             LOGD("[spoof] %s = %s", name, value);
            return strlen(value);
        }
    }
    if (orig_system_property_get) {
        return orig_system_property_get(name, value);
    }
    value[0] = '\0';
    return 0;
}

int my_system_property_read(const prop_info *info, char *name, char *value) {
    if (orig_system_property_read == nullptr) return 0;
    int length = orig_system_property_read(info, name, value);
    if (length >= 0 && copy_sim_operator_property(name, value)) {
        length = static_cast<int>(strlen(value));
    } else if (length >= 0 && name != nullptr && value != nullptr
            && hide_sim_operator_info.load() && is_sim_operator_identity_property(name)) {
        value[0] = '\0';
        length = 0;
    } else if (length >= 0 && name != nullptr && value != nullptr
            && hide_cpu_gpu_info.load() && is_cpu_gpu_identity_property(name)) {
        strcpy(value, "unknown");
        length = 7;
    } else if (length >= 0 && name != nullptr && value != nullptr
            && copy_custom_build_prop(name, value)) {
        length = static_cast<int>(strlen(value));
        LOGD("[build props] %s overridden", name);
    } else if (length >= 0 && name != nullptr && value != nullptr
            && strcmp(name, "ro.build.fingerprint") == 0) {
        length = static_cast<int>(copy_build_fingerprint(value));
        LOGD("[spoof] %s overridden", name);
    } else if (length >= 0 && name != nullptr && value != nullptr
            && is_product_model_property(name)) {
        length = static_cast<int>(copy_device_model(value));
        LOGD("[spoof] %s overridden", name);
    }
    return length;
}

struct PropertyReadCallbackContext {
    SystemPropertyReadCallback callback;
    void *cookie;
};

static void property_read_callback_thunk(
        void *cookie, const char *name, const char *value, uint32_t serial) {
    PropertyReadCallbackContext *context =
            static_cast<PropertyReadCallbackContext *>(cookie);
    std::string simulatedValue;
    if (find_sim_operator_property(name, &simulatedValue)) {
        context->callback(context->cookie, name, simulatedValue.c_str(), serial);
        return;
    }
    if (hide_sim_operator_info.load() && is_sim_operator_identity_property(name)) {
        context->callback(context->cookie, name, "", serial);
        return;
    }
    if (hide_cpu_gpu_info.load() && is_cpu_gpu_identity_property(name)) {
        context->callback(context->cookie, name, "unknown", serial);
        return;
    }
    char customValue[PROP_VALUE_MAX];
    if (copy_custom_build_prop(name, customValue)) {
        context->callback(context->cookie, name, customValue, serial);
        return;
    }
    if (name != nullptr && strcmp(name, "ro.build.fingerprint") == 0) {
        char fingerprint[PROP_VALUE_MAX];
        copy_build_fingerprint(fingerprint);
        context->callback(context->cookie, name, fingerprint, serial);
        return;
    }
    if (is_product_model_property(name)) {
        char model[PROP_VALUE_MAX];
        copy_device_model(model);
        context->callback(context->cookie, name, model, serial);
        return;
    }
    context->callback(context->cookie, name, value, serial);
}

void my_system_property_read_callback(
        const prop_info *info, SystemPropertyReadCallback callback, void *cookie) {
    if (orig_system_property_read_callback == nullptr || callback == nullptr) return;
    PropertyReadCallbackContext context = {callback, cookie};
    orig_system_property_read_callback(info, property_read_callback_thunk, &context);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_niunaijun_blackbox_core_NativeCore_setBuildFingerprint(
        JNIEnv *env, jclass, jstring fingerprint) {
    const char *requested = fingerprint == nullptr ? nullptr : env->GetStringUTFChars(fingerprint, nullptr);
    if (fingerprint != nullptr && requested == nullptr) return JNI_FALSE;

    size_t length = requested == nullptr ? 0 : strlen(requested);
    if (length >= PROP_VALUE_MAX) {
        if (requested != nullptr) env->ReleaseStringUTFChars(fingerprint, requested);
        return JNI_FALSE;
    }
    for (size_t i = 0; i < length; i++) {
        if (requested[i] < 0x21 || requested[i] > 0x7e) {
            if (requested != nullptr) env->ReleaseStringUTFChars(fingerprint, requested);
            return JNI_FALSE;
        }
    }

    pthread_mutex_lock(&build_fingerprint_mutex);
    if (length == 0) {
        memcpy(build_fingerprint, DEFAULT_BUILD_FINGERPRINT, sizeof(DEFAULT_BUILD_FINGERPRINT));
    } else {
        memcpy(build_fingerprint, requested, length);
        build_fingerprint[length] = '\0';
    }
    pthread_mutex_unlock(&build_fingerprint_mutex);
    if (requested != nullptr) env->ReleaseStringUTFChars(fingerprint, requested);

    // Build.FINGERPRINT is cached as a static final field on some Android versions.
    // Set the property first, then update the field for processes where Build was
    // initialized before the native hook was configured.
    jclass buildClass = env->FindClass("android/os/Build");
    if (buildClass == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return JNI_FALSE;
    }
    jfieldID fingerprintField = env->GetStaticFieldID(
            buildClass, "FINGERPRINT", "Ljava/lang/String;");
    if (fingerprintField == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(buildClass);
        return JNI_FALSE;
    }
    // requested is released above, so build the Java string from the guarded native value.
    pthread_mutex_lock(&build_fingerprint_mutex);
    jstring activeValue = env->NewStringUTF(build_fingerprint);
    pthread_mutex_unlock(&build_fingerprint_mutex);
    if (activeValue == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(buildClass);
        return JNI_FALSE;
    }
    env->SetStaticObjectField(buildClass, fingerprintField, activeValue);
    bool success = !env->ExceptionCheck();
    if (!success) env->ExceptionClear();
    env->DeleteLocalRef(activeValue);
    env->DeleteLocalRef(buildClass);
    if (success) {
        LOGD("Build.FINGERPRINT override applied length=%zu", length);
    } else {
        LOGD("Build.FINGERPRINT field update failed");
    }
    return success ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_niunaijun_blackbox_core_NativeCore_setDeviceModel(
        JNIEnv *env, jclass, jstring model) {
    const char *requested = model == nullptr ? nullptr : env->GetStringUTFChars(model, nullptr);
    if (model != nullptr && requested == nullptr) return JNI_FALSE;

    size_t length = requested == nullptr ? 0 : strlen(requested);
    if (length == 0 || length >= PROP_VALUE_MAX) {
        if (requested != nullptr) env->ReleaseStringUTFChars(model, requested);
        return JNI_FALSE;
    }
    for (size_t i = 0; i < length; i++) {
        if (requested[i] < 0x20 || requested[i] > 0x7e) {
            if (requested != nullptr) env->ReleaseStringUTFChars(model, requested);
            return JNI_FALSE;
        }
    }

    pthread_mutex_lock(&device_model_mutex);
    memcpy(device_model, requested, length);
    device_model[length] = '\0';
    pthread_mutex_unlock(&device_model_mutex);
    env->ReleaseStringUTFChars(model, requested);

    jclass buildClass = env->FindClass("android/os/Build");
    if (buildClass == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return JNI_FALSE;
    }
    jfieldID modelField = env->GetStaticFieldID(buildClass, "MODEL", "Ljava/lang/String;");
    if (modelField == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(buildClass);
        return JNI_FALSE;
    }
    pthread_mutex_lock(&device_model_mutex);
    jstring activeValue = env->NewStringUTF(device_model);
    pthread_mutex_unlock(&device_model_mutex);
    if (activeValue == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(buildClass);
        return JNI_FALSE;
    }
    env->SetStaticObjectField(buildClass, modelField, activeValue);
    bool success = !env->ExceptionCheck();
    if (!success) env->ExceptionClear();
    env->DeleteLocalRef(activeValue);
    env->DeleteLocalRef(buildClass);
    if (success) {
        LOGD("Build.MODEL override applied length=%zu", length);
    } else {
        LOGD("Build.MODEL field update failed");
    }
    return success ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_top_niunaijun_blackbox_core_NativeCore_setBuildPropsNative(
        JNIEnv *env, jclass, jobjectArray propertyNames, jobjectArray values) {
    if (propertyNames == nullptr || values == nullptr) return JNI_FALSE;
    jsize nameCount = env->GetArrayLength(propertyNames);
    jsize valueCount = env->GetArrayLength(values);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return JNI_FALSE;
    }
    if (nameCount != valueCount || nameCount > 64) return JNI_FALSE;

    std::unordered_map<std::string, std::string> requestedValues;
    std::unordered_map<std::string, std::string> nextProperties;
    for (jsize index = 0; index < nameCount; index++) {
        jstring nameString = static_cast<jstring>(env->GetObjectArrayElement(propertyNames, index));
        jstring valueString = static_cast<jstring>(env->GetObjectArrayElement(values, index));
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            if (nameString != nullptr) env->DeleteLocalRef(nameString);
            if (valueString != nullptr) env->DeleteLocalRef(valueString);
            return JNI_FALSE;
        }
        if (nameString == nullptr) {
            if (valueString != nullptr) env->DeleteLocalRef(valueString);
            return JNI_FALSE;
        }

        const char *nameChars = env->GetStringUTFChars(nameString, nullptr);
        const char *valueChars = valueString == nullptr ? nullptr : env->GetStringUTFChars(valueString, nullptr);
        if (nameChars == nullptr || (valueString != nullptr && valueChars == nullptr)) {
            if (env->ExceptionCheck()) env->ExceptionClear();
            if (nameChars != nullptr) env->ReleaseStringUTFChars(nameString, nameChars);
            if (valueChars != nullptr) env->ReleaseStringUTFChars(valueString, valueChars);
            env->DeleteLocalRef(nameString);
            if (valueString != nullptr) env->DeleteLocalRef(valueString);
            return JNI_FALSE;
        }

        std::string name(nameChars);
        std::string value(valueChars == nullptr ? "" : valueChars);
        env->ReleaseStringUTFChars(nameString, nameChars);
        if (valueChars != nullptr) env->ReleaseStringUTFChars(valueString, valueChars);
        env->DeleteLocalRef(nameString);
        if (valueString != nullptr) env->DeleteLocalRef(valueString);

        bool knownName = system_property_for_build_prop(name.c_str()) != nullptr
                || strcmp(name.c_str(), "osVersion") == 0
                || strcmp(name.c_str(), "sdkIntFull") == 0;
        if (!knownName || value.size() >= PROP_VALUE_MAX) return JNI_FALSE;
        for (unsigned char character : value) {
            if (character < 0x20 || character > 0x7e) return JNI_FALSE;
        }
        if (!value.empty()) requestedValues[name] = value;
    }

    auto parseInt = [&requestedValues](const char *name, jint *parsed, bool mustBePositive) {
        auto entry = requestedValues.find(name);
        if (entry == requestedValues.end()) return true;
        char *end = nullptr;
        long long number = strtoll(entry->second.c_str(), &end, 10);
        if (end == entry->second.c_str() || *end != '\0'
                || (mustBePositive ? number < 1 : number < 0)
                || number > std::numeric_limits<jint>::max()) return false;
        *parsed = static_cast<jint>(number);
        return true;
    };
    jint sdkIntValue = 0;
    jint previewSdkIntValue = 0;
    jint mediaPerformanceClassValue = 0;
    jint sdkIntFullValue = 0;
    auto sdkInt = requestedValues.find("sdkInt");
    auto sdkIntFull = requestedValues.find("sdkIntFull");
    if (!parseInt("sdkInt", &sdkIntValue, true)
            || !parseInt("previewSdkInt", &previewSdkIntValue, false)
            || !parseInt("mediaPerformanceClass", &mediaPerformanceClassValue, false)
            || !parseInt("sdkIntFull", &sdkIntFullValue, false)) return JNI_FALSE;

    auto deviceName = requestedValues.find("deviceName");
    auto model = requestedValues.find("model");
    std::unordered_map<std::string, std::string> explicitProductPartitionOverrides;
    for (const auto &entry : requestedValues) {
        if (entry.first == "osVersion" || entry.first == "sdkIntFull") continue;
        // EGL/Vulkan/gralloc properties select native driver libraries present on the host.
        // A cloned device profile cannot replace those libraries, and an invented value can abort rendering.
        if (entry.first == "hardwareEgl" || entry.first == "hardwareVulkan"
                || entry.first == "hardwareGralloc") continue;
        if (is_explicit_product_partition_property(entry.first.c_str())) {
            explicitProductPartitionOverrides[entry.first] = entry.second;
            continue;
        }
        const char *propertyName = system_property_for_build_prop(entry.first.c_str());
        if (propertyName == nullptr) continue;

        if (entry.first == "deviceName") {
            nextProperties[propertyName] = entry.second;
            if (model == requestedValues.end()) {
                nextProperties["ro.product.model"] = entry.second;
            }
        } else if (entry.first == "time") {
            char *end = nullptr;
            long long milliseconds = strtoll(entry.second.c_str(), &end, 10);
            if (end == entry.second.c_str() || *end != '\0' || milliseconds < 0) {
                return JNI_FALSE;
            }
            nextProperties[propertyName] = std::to_string(milliseconds / 1000);
        } else {
            nextProperties[propertyName] = entry.second;
        }

        const char *productSuffix = nullptr;
        if (entry.first == "manufacturer") productSuffix = "manufacturer";
        else if (entry.first == "brand") productSuffix = "brand";
        else if (entry.first == "device") productSuffix = "device";
        else if (entry.first == "model") productSuffix = "model";
        else if (entry.first == "product") productSuffix = "name";
        if (productSuffix != nullptr) {
            add_product_partition_properties(&nextProperties, productSuffix, entry.second);
        }

        const char *buildSuffix = nullptr;
        if (entry.first == "fingerprint") buildSuffix = "fingerprint";
        else if (entry.first == "build") buildSuffix = "id";
        else if (entry.first == "display") buildSuffix = "display.id";
        else if (entry.first == "tags") buildSuffix = "tags";
        else if (entry.first == "type") buildSuffix = "type";
        else if (entry.first == "user") buildSuffix = "user";
        else if (entry.first == "incremental") buildSuffix = "version.incremental";
        else if (entry.first == "release") buildSuffix = "version.release";
        else if (entry.first == "baseOs") buildSuffix = "version.base_os";
        else if (entry.first == "codename") buildSuffix = "version.codename";
        else if (entry.first == "releaseOrCodename") buildSuffix = "version.release_or_codename";
        else if (entry.first == "releaseOrPreviewDisplay") {
            buildSuffix = "version.release_or_preview_display";
        }
        else if (entry.first == "sdkInt") buildSuffix = "version.sdk";
        else if (entry.first == "previewSdkInt") buildSuffix = "version.preview_sdk";
        else if (entry.first == "securityPatch") buildSuffix = "version.security_patch";
        if (buildSuffix != nullptr) {
            add_build_partition_properties(&nextProperties, buildSuffix, entry.second);
        }
    }

    if (model != requestedValues.end()) {
        add_product_model_properties(&nextProperties, model->second);
    } else if (deviceName != requestedValues.end()) {
        add_product_model_properties(&nextProperties, deviceName->second);
    }
    auto supportedAbis = requestedValues.find("supportedAbis");
    if (supportedAbis != requestedValues.end()) {
        size_t firstSeparator = supportedAbis->second.find(',');
        std::string firstAbi = supportedAbis->second.substr(0, firstSeparator);
        if (!firstAbi.empty()) nextProperties["ro.product.cpu.abi"] = firstAbi;
        if (firstSeparator != std::string::npos) {
            size_t secondStart = firstSeparator + 1;
            size_t secondSeparator = supportedAbis->second.find(',', secondStart);
            std::string secondAbi = supportedAbis->second.substr(secondStart,
                    secondSeparator == std::string::npos ? std::string::npos
                                                        : secondSeparator - secondStart);
            nextProperties["ro.product.cpu.abi2"] = secondAbi;
        } else {
            nextProperties["ro.product.cpu.abi2"] = "";
        }
    }
    if (sdkIntFull != requestedValues.end()) {
        nextProperties["ro.build.version.sdk_minor"] = std::to_string(sdkIntFullValue % 100000);
    }
    auto serial = requestedValues.find("serial");
    if (serial != requestedValues.end()) {
        nextProperties["ro.boot.serialno"] = serial->second;
    }
    for (const auto &entry : explicitProductPartitionOverrides) {
        // Build.MODEL has one virtual value; partition-specific model entries must not
        // reintroduce stale or conflicting values after the shared model was applied.
        if (is_product_model_property(entry.first.c_str())) continue;
        nextProperties[entry.first] = entry.second;
    }

    jclass buildClass = env->FindClass("android/os/Build");
    if (buildClass == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return JNI_FALSE;
    }
    bool success = true;
    for (const auto &entry : requestedValues) {
        const char *fieldName = build_field_for_build_prop(entry.first.c_str());
        if (fieldName != nullptr && entry.first != "deviceName") {
            bool optionalField = entry.first == "sku" || entry.first == "odmSku"
                    || entry.first == "socManufacturer" || entry.first == "socModel"
                    || entry.first == "strongboxManufacturer" || entry.first == "strongboxModel";
            success = set_build_string_field(env, buildClass, fieldName, entry.second.c_str(),
                    !optionalField) && success;
        }
    }
    const char *stringArrayFields[] = {
            "supportedAbis", "SUPPORTED_ABIS",
            "supported32BitAbis", "SUPPORTED_32_BIT_ABIS",
            "supported64BitAbis", "SUPPORTED_64_BIT_ABIS"
    };
    for (int index = 0; index < 6; index += 2) {
        auto entry = requestedValues.find(stringArrayFields[index]);
        if (entry == requestedValues.end()) continue;
        success = set_build_string_array_field(env, buildClass, stringArrayFields[index + 1],
                entry->second) && success;
        size_t separator = entry->second.find(',');
        std::string first = entry->second.substr(0, separator);
        std::string second;
        if (separator != std::string::npos) {
            size_t secondStart = separator + 1;
            size_t secondEnd = entry->second.find(',', secondStart);
            second = entry->second.substr(secondStart,
                    secondEnd == std::string::npos ? std::string::npos : secondEnd - secondStart);
        }
        if (index == 0 && !first.empty()) {
            success = set_build_string_field(env, buildClass, "CPU_ABI", first.c_str(), false) && success;
            success = set_build_string_field(env, buildClass, "CPU_ABI2", second.c_str(), false) && success;
        }
    }
    jclass versionClass = env->FindClass("android/os/Build$VERSION");
    if (versionClass == nullptr || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        success = false;
    } else {
        auto setVersionString = [&requestedValues, &success, env, versionClass](
                const char *key, const char *field, bool required) {
            auto entry = requestedValues.find(key);
            if (entry != requestedValues.end()) {
                success = set_version_string_field(env, versionClass, field,
                        entry->second.c_str(), required) && success;
            }
        };
        setVersionString("release", "RELEASE", true);
        setVersionString("baseOs", "BASE_OS", false);
        setVersionString("codename", "CODENAME", true);
        setVersionString("incremental", "INCREMENTAL", true);
        setVersionString("securityPatch", "SECURITY_PATCH", false);
        setVersionString("releaseOrCodename", "RELEASE_OR_CODENAME", false);
        setVersionString("releaseOrPreviewDisplay", "RELEASE_OR_PREVIEW_DISPLAY", false);
        if (sdkInt != requestedValues.end()) {
            success = set_version_int_field(env, versionClass, "SDK_INT", sdkIntValue) && success;
            jstring sdkValue = env->NewStringUTF(sdkInt->second.c_str());
            jfieldID sdkField = env->GetStaticFieldID(versionClass, "SDK", "Ljava/lang/String;");
            if (sdkValue == nullptr || sdkField == nullptr || env->ExceptionCheck()) {
                if (env->ExceptionCheck()) env->ExceptionClear();
                success = false;
            } else {
                env->SetStaticObjectField(versionClass, sdkField, sdkValue);
                if (env->ExceptionCheck()) { env->ExceptionClear(); success = false; }
            }
            if (sdkValue != nullptr) env->DeleteLocalRef(sdkValue);
        }
        auto previewSdkInt = requestedValues.find("previewSdkInt");
        if (previewSdkInt != requestedValues.end()) {
            success = set_version_int_field(env, versionClass, "PREVIEW_SDK_INT",
                    previewSdkIntValue) && success;
        }
        auto mediaPerformanceClass = requestedValues.find("mediaPerformanceClass");
        if (mediaPerformanceClass != requestedValues.end()) {
            success = set_version_int_field(env, versionClass, "MEDIA_PERFORMANCE_CLASS",
                    mediaPerformanceClassValue, false) && success;
        }
        if (sdkIntFull != requestedValues.end()) {
            success = set_version_int_field(env, versionClass, "SDK_INT_FULL",
                    sdkIntFullValue, false) && success;
        }
        env->DeleteLocalRef(versionClass);
    }
    if (model == requestedValues.end() && deviceName != requestedValues.end()) {
        success = set_build_string_field(env, buildClass, "MODEL", deviceName->second.c_str()) && success;
    }
    auto buildTime = requestedValues.find("time");
    if (buildTime != requestedValues.end()) {
        char *end = nullptr;
        long long milliseconds = strtoll(buildTime->second.c_str(), &end, 10);
        if (end == buildTime->second.c_str() || *end != '\0' || milliseconds < 0) {
            success = false;
        } else {
            jfieldID timeField = env->GetStaticFieldID(buildClass, "TIME", "J");
            if (timeField == nullptr || env->ExceptionCheck()) {
                if (env->ExceptionCheck()) env->ExceptionClear();
                success = false;
            } else {
                env->SetStaticLongField(buildClass, timeField, static_cast<jlong>(milliseconds));
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    success = false;
                }
            }
        }
    }
    auto osVersion = requestedValues.find("osVersion");
    if (osVersion != requestedValues.end()) {
        jclass systemClass = env->FindClass("java/lang/System");
        if (systemClass == nullptr || env->ExceptionCheck()) {
            if (env->ExceptionCheck()) env->ExceptionClear();
            success = false;
        } else {
            jmethodID setProperty = env->GetStaticMethodID(systemClass, "setProperty",
                    "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
            jstring key = env->NewStringUTF("os.version");
            jstring value = env->NewStringUTF(osVersion->second.c_str());
            if (setProperty == nullptr || key == nullptr || value == nullptr || env->ExceptionCheck()) {
                if (env->ExceptionCheck()) env->ExceptionClear();
                success = false;
            } else {
                jobject previousValue = env->CallStaticObjectMethod(systemClass, setProperty, key, value);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    success = false;
                }
                if (previousValue != nullptr) env->DeleteLocalRef(previousValue);
            }
            if (key != nullptr) env->DeleteLocalRef(key);
            if (value != nullptr) env->DeleteLocalRef(value);
            env->DeleteLocalRef(systemClass);
        }
    }
    env->DeleteLocalRef(buildClass);
    if (!success) return JNI_FALSE;

    {
        std::lock_guard<std::mutex> lock(custom_build_props_mutex);
        custom_build_props.swap(nextProperties);
    }
    LOGD("Applied %zu custom build properties", requestedValues.size());
    return JNI_TRUE;
}

void install_property_get_hook() {
    void* handle = xdl_open("libc.so", XDL_DEFAULT);
    void* getTarget = xdl_dsym(handle, "__system_property_get", nullptr);
    if (getTarget) {
        if (DobbyHook(getTarget, (void*)my_system_property_get, (void**)&orig_system_property_get) == 0) {
            LOGD("Legacy property getter hook installed");
        } else {
            LOGD("Property getter hook failed");
        }
    }

    void* readTarget = xdl_dsym(handle, "__system_property_read", nullptr);
    if (readTarget) {
        if (DobbyHook(readTarget, (void*)my_system_property_read,
                      (void**)&orig_system_property_read) != 0) {
            LOGD("Property reader hook failed");
        }
    }

    void* callbackTarget = xdl_dsym(handle, "__system_property_read_callback", nullptr);
    if (callbackTarget) {
        if (DobbyHook(callbackTarget, (void*)my_system_property_read_callback,
                      (void**)&orig_system_property_read_callback) != 0) {
            LOGD("Property callback hook failed");
        }
    }
    xdl_close(handle);

}


__attribute__((constructor)) void init_virtual_spoof()
{
    install_property_get_hook();
    LOGD("VirtualSpoof: property hooks loaded");
}
