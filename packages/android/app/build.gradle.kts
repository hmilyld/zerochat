import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// 自签名分发：密钥与口令都在本地 keystore.properties（已 gitignore），不入库。
val keystorePropertiesFile = rootProject.file("keystore.properties")
val hasReleaseSigning = keystorePropertiesFile.exists()
val keystoreProperties = Properties().apply {
    if (hasReleaseSigning) keystorePropertiesFile.inputStream().use { load(it) }
}

// 更新清单地址：默认取本仓库最新 Release 的静态资产（CDN 直链，不走 GitHub API）。
// 自建分发时用 -PzchatUpdateFeedUrl=https://.../update.json 覆盖；
// 显式传空（-PzchatUpdateFeedUrl=）表示关闭在线更新。
val updateFeedOverride = providers.gradleProperty("zchatUpdateFeedUrl").orNull
val updateFeedUrl = when {
    updateFeedOverride == null ->
        "https://github.com/hmilyld/zerochat/releases/latest/download/update.json"

    updateFeedOverride.isBlank() -> ""
    else -> updateFeedOverride.trim()
}

android {
    namespace = "com.hmilyld.zchat"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.hmilyld.zchat"
        minSdk = 26
        targetSdk = 36
        versionCode = 25
        versionName = "0.5.5"

        // 地址是编译期写死的：debug 默认指向模拟器宿主机，release 必须显式传入且为 https。
        val relayBaseUrl = providers.gradleProperty("zchatRelayBaseUrl").orNull
            ?: "http://10.0.2.2:3002"
        buildConfigField("String", "RELAY_BASE_URL", "\"$relayBaseUrl\"")
        buildConfigField("String", "UPDATE_FEED_URL", "\"$updateFeedUrl\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // release 包里的地址是最终地址，写错了就等于发一个连不上服务器的包。
            // 构建时直接拦下来，而不是等用户装上去发现"网络不可用"。
            if (gradle.startParameter.taskNames.any { it.contains("Release") }) {
                val url = providers.gradleProperty("zchatRelayBaseUrl").orNull
                require(!url.isNullOrBlank()) {
                    "release 构建必须指定 -PzchatRelayBaseUrl=https://<host>（当前会回退到模拟器地址）"
                }
                require(url!!.startsWith("https://")) {
                    "release 的 relay 地址必须是 https://，当前为 $url（release 禁止明文）"
                }
                buildConfigField("String", "RELAY_BASE_URL", "\"$url\"")
                require(updateFeedUrl.isBlank() || updateFeedUrl.startsWith("https://")) {
                    "release 的更新地址必须是 https:// 或留空（关闭更新），当前为 $updateFeedUrl"
                }
            }
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(project(":core:crypto"))
    implementation(project(":core:network"))
    implementation(project(":core:data"))
    implementation(project(":core:designsystem"))
    implementation(project(":feature:room"))
    implementation(project(":feature:chat"))
    implementation(project(":feature:update"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)

    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.kotlinx.serialization.json)

    debugImplementation(libs.compose.ui.tooling)
}
