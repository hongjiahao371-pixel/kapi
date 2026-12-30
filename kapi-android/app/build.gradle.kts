import java.net.URI

plugins {
    id("com.android.application")
    // 不 apply org.jetbrains.kotlin.android —— AGP 9 自带 Kotlin 支持，
    // 再显式 apply 一次会直接失败。core 仍然是纯 JVM 模块，所以 kotlin.jvm
    // 依然需要在根里声明着。
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "kapi.ledger"
    compileSdk = 36
    val legacySigningMigration = providers.gradleProperty("kapiLegacySigningMigration").orNull == "true"

    defaultConfig {
        applicationId = "kapi.ledger"
        minSdk = if (legacySigningMigration) 28 else 26
        targetSdk = 36
        // 明确标识本轮修复版，避免同一天不同构建无法从系统版本辨认。
        val beta = providers.gradleProperty("kapiBeta").orNull?.toInt()
        require(beta == null || (!legacySigningMigration && beta in 1..99))
        // Reserve 99 increasing preview codes below each stable release.
        val patch = 251
        versionCode = 2073308 + (patch - 209) * 100 + (beta ?: 100)
        versionName = "0.1." + patch + (beta?.let { "-beta." + it } ?: "")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Only set these after the vendor approves this exact package/signature/scenario.
        // Identifiers are public configuration, never client_secret/API keys.
        fun vendorValue(name: String): String {
            val value = providers.gradleProperty(name).orNull.orEmpty()
            require(value.matches(Regex("[A-Za-z0-9_.-]{0,80}"))) { "Invalid vendor identifier: $name" }
            return value
        }
        val xiaomiAppId = vendorValue("kapiXiaomiLiveAppId")
        val xiaomiBusiness = vendorValue("kapiXiaomiLiveBusiness")
        val vivoScene = vendorValue("kapiVivoLiveScene")
        val vendorApproved = providers.gradleProperty("kapiVendorLiveApproved").orNull == "true"
        buildConfigField("boolean", "VENDOR_LIVE_APPROVED", vendorApproved.toString())
        buildConfigField("String", "XIAOMI_LIVE_APP_ID", "\"$xiaomiAppId\"")
        buildConfigField("String", "XIAOMI_LIVE_BUSINESS", "\"$xiaomiBusiness\"")
        buildConfigField("String", "VIVO_LIVE_SCENE", "\"$vivoScene\"")
        manifestPlaceholders["xiaomiLiveAppId"] = xiaomiAppId
        manifestPlaceholders["xiaomiLiveDebug"] = "false"
        val commerceUrl = providers.gradleProperty("kapiCommerceUrl").orNull.orEmpty().trimEnd('/')
        require(commerceUrl.isEmpty() || URI(commerceUrl).let { it.scheme=="https" && !it.host.isNullOrBlank() && it.userInfo==null && it.rawQuery==null && it.fragment==null }) { "Commerce service must use HTTPS" }
        val commerceEnabled = providers.gradleProperty("kapiPaymentsEnabled").orNull == "true"
        require(!commerceEnabled || commerceUrl.isNotEmpty()) { "Purchase service is not configured" }
        buildConfigField("String", "COMMERCE_URL", "\"$commerceUrl\"")
        buildConfigField("boolean", "PAYMENTS_ENABLED", commerceEnabled.toString())
        buildConfigField("String", "WECHAT_PAYMENT_APP_ID", "\"${vendorValue("kapiWechatPaymentAppId")}\"")
        buildConfigField("String", "ALIPAY_PAYMENT_APP_ID", "\"${vendorValue("kapiAlipayPaymentAppId")}\"")
    }

    // Allows the same isolated business checks to run against the minified distribution.
    testBuildType = providers.gradleProperty("kapiTestBuildType").orElse("debug").get().also {
        require(it in setOf("debug", "distribution")) { "Unsupported instrumentation build type" }
    }

    val productionKeystore = providers.environmentVariable("KAPI_RELEASE_KEYSTORE").orNull
    if (productionKeystore != null) {
        signingConfigs.create("production") {
            storeFile = file(productionKeystore)
            storePassword = providers.environmentVariable("KAPI_RELEASE_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("KAPI_RELEASE_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("KAPI_RELEASE_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        release {
            if (legacySigningMigration) {
                // Signed separately with the existing internal certificate's v3 lineage.
                applicationIdSuffix = providers.gradleProperty("kapiDebugSuffix").orNull ?: ".debug"
            } else if (productionKeystore != null) {
                signingConfig = signingConfigs.getByName("production")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            manifestPlaceholders["xiaomiLiveDebug"] = "false"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // In-place internal distribution: same package/signature as existing testers,
        // but actual release compiler/R8 settings. Keeps the diagnostic export feature.
        create("distribution") {
            initWith(getByName("release"))
            applicationIdSuffix = (project.findProperty("kapiDebugSuffix") as String?) ?: ".debug"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            testProguardFile("test-proguard-rules.pro")
        }
        debug {
            manifestPlaceholders["xiaomiLiveDebug"] = "true"
            // 可用 -PkapiDebugSuffix=.glasstest 改成别的后缀，产出**并存包**。
            //
            // 起因：手机上已经有一个 kapi.ledger.debug，但签名用的是另一把
            // debug keystore（本机 36:47:96…，手机 5AADFC72…），
            // `adb install -r` 直接被 INSTALL_FAILED_UPDATE_INCOMPATIBLE 拒掉。
            // 覆盖不了就只能卸载重装，而那会连同 Room 数据库一起清掉。
            // 换后缀装成另一个包，两边都在，谁也不动谁。
            applicationIdSuffix =
                (project.findProperty("kapiDebugSuffix") as String?) ?: ".debug"
        }
    }

    if (project.findProperty("kapiDebugSuffix") == ".verify") {
        sourceSets.getByName("debug").res.srcDir("src/verify/res")
        sourceSets.getByName("distribution").res.srcDir("src/verify/res")
    }
    if (project.findProperty("kapiDebugSuffix") == ".familyverify") {
        sourceSets.getByName("debug").res.srcDir("src/familyverify/res")
        sourceSets.getByName("distribution").res.srcDir("src/familyverify/res")
    }
    if (project.findProperty("kapiDebugSuffix") == ".syncverify") {
        sourceSets.getByName("debug").res.srcDir("src/syncverify/res")
        sourceSets.getByName("distribution").res.srcDir("src/syncverify/res")
    }
    if (project.findProperty("kapiDebugSuffix") == ".proverify") {
        sourceSets.getByName("debug").res.srcDir("src/proverify/res")
        sourceSets.getByName("distribution").res.srcDir("src/proverify/res")
    }
    if (project.findProperty("kapiDebugSuffix") == ".recoveryverify") {
        sourceSets.getByName("debug").res.srcDir("src/recoveryverify/res")
        sourceSets.getByName("distribution").res.srcDir("src/recoveryverify/res")
    }
    if (project.findProperty("kapiDebugSuffix") == ".a11yverify") {
        sourceSets.getByName("debug").res.srcDir("src/a11yverify/res")
        sourceSets.getByName("distribution").res.srcDir("src/a11yverify/res")
    }
    if (project.findProperty("kapiDebugSuffix") == ".stockverify") {
        sourceSets.getByName("debug").res.srcDir("src/stockverify/res")
        sourceSets.getByName("distribution").res.srcDir("src/stockverify/res")
        buildTypes.getByName("distribution").proguardFile("stock-verification-proguard.pro")
    }
    // Verification packages must not capture the user's daily payment pages after acceptance.
    // A physical capture test must explicitly enable this component and disable it afterwards.
    // A verification suffix must never disable the production release service.
    defaultConfig.manifestPlaceholders["paymentCaptureEnabled"] = "true"
    val testCaptureEnabled = (project.findProperty("kapiDebugSuffix") in listOf(null,".debug")).toString()
    buildTypes.getByName("debug").manifestPlaceholders["paymentCaptureEnabled"] = testCaptureEnabled
    buildTypes.getByName("distribution").manifestPlaceholders["paymentCaptureEnabled"] = testCaptureEnabled

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        // BuildConfig 从 AGP 8 起默认**不生成**，必须显式打开。
        // 设置页要显示版本号（判断手机上是不是最新包），少了这一行就是
        // `Unresolved reference 'BuildConfig'`，编译直接失败——
        // 而 g.ps1 的产物校验会拦住旧包，所以失败是"响亮"的，不会静默交出旧包。
        buildConfig = true
    }

    sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")

    // Permit read-only direct mapping of the large, optional merchant recognizer.
    androidResources { noCompress += "onnx" }

    packaging {
        // Compress native libraries for direct distribution of the universal APK.
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/LICENSE.md",
            "/META-INF/LICENSE-notice.md",
        )
    }
}

ksp {
    // Room 的 schema 导出目录。**必须在还没有真实用户数据之前就开着**——
    // 上线之后再想补迁移测试就来不及了，那时候每一版 schema 都已经在别人手机上了。
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    // 端侧中文 OCR（bundled 变体，模型在 APK 里，离线可用）
    implementation(libs.mlkit.text.recognition.chinese)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation(libs.kotlinx.serialization.json)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation(libs.okhttp)
    implementation("com.tencent.mm.opensdk:wechat-sdk-android:6.8.40")
    implementation("com.alipay.sdk:alipaysdk-android:15.8.42@aar")
    implementation("androidx.browser:browser:1.10.0")

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.activity.compose)
    implementation(libs.work.runtime.ktx)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    // 与现有 Compose 1.9.4 匹配；底栏采样单份内容。
    implementation("dev.chrisbanes.haze:haze:1.7.1")
    implementation(libs.navigation.compose)

    implementation(libs.datastore.preferences)
    implementation(libs.security.crypto)

    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // runner 必须显式加。ext:junit 只带 core/monitor/storage，不带 runner，
    // 少了它 instrumentation 在设备上 ClassNotFound，而 Gradle 报「成功、0 用例」。
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.work.testing)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
