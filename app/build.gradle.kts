plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("com.chaquo.python")
}

import java.util.Properties

// CI передаёт версию из тега; локально — запасные значения.
val appVersionCode = providers.gradleProperty("ciVersionCode").orNull?.toIntOrNull() ?: 77
val appVersionName = providers.gradleProperty("ciVersionName").orNull ?: "1.6.0-dev"

// Подпись: сначала переменные окружения (секреты CI), затем key/release.properties.
val releaseProperties = Properties()
val releasePropertiesFile = rootProject.file("key/release.properties")
if (releasePropertiesFile.exists()) {
    releasePropertiesFile.inputStream().use(releaseProperties::load)
}

fun releaseSecret(envName: String, propertyName: String): String? =
    (System.getenv(envName) ?: releaseProperties.getProperty(propertyName))?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFile = releaseSecret("RELEASE_STORE_FILE", "storeFile")?.let(rootProject::file)
val releaseStorePassword = releaseSecret("RELEASE_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = releaseSecret("RELEASE_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = releaseSecret("RELEASE_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = releaseStoreFile?.exists() == true &&
    releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null
if (!hasReleaseSigning) {
    logger.warn("MiUnlockApp: release keystore is not configured — release builds use the DEBUG key.")
}

android {
    namespace = "com.miunlock.app"
    compileSdk = 37

    // Юнит-тесты идут на JVM, где android.util.Log отсутствует. Возврат
    // значений по умолчанию позволяет проверять логику, которая пишет в журнал.
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    defaultConfig {
        applicationId = "com.miunlock.app"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        vectorDrawables { useSupportLibrary = true }
        // ARM для телефонов и x86_64 для Chromebook (ARCVM). Переопределить
        // список можно через -PabiFilters=arm64-v8a
        val abis = (project.findProperty("abiFilters") as String?)
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        ndk {
            if (abis.isNullOrEmpty()) {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
            } else {
                abiFilters.addAll(abis)
            }
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // Неподписанный APK не устанавливается, поэтому без ключа берём debug.
            // Публикацию такой сборки останавливает проверка подписи в CI.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Лише мови застосунку: бібліотеки AndroidX приносять ще кілька десятків.
    androidResources { localeFilters += listOf("en", "uk", "zh", "zh-rCN") }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // Тести екранів малюють їх у build/screens — видно без телефона.
                it.systemProperty("roborazzi.test.record", "true")
                it.maxHeapSize = "2g"
                // Robolectric відкриває файл через FileProvider рефлексією до FileDescriptor.
                it.jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED")
            }
        }
    }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

tasks.register<Copy>("copyReleaseApk") {
    dependsOn("assembleRelease")
    from(layout.buildDirectory.file("outputs/apk/release/app-release.apk"))
    into(rootProject.layout.projectDirectory.dir("release"))
    rename { "MiUnlockApp_$appVersionName.apk" }
}

// Robolectric 4.18 uses i7 SDK jars. Keep these in sync with @Config and compileSdk.
// Resolve once through Gradle so the test JVM never needs a separate Maven download.
// Resolve separately: Gradle would otherwise select only the highest version of this module.
val robolectricSdks = listOf("12-robolectric-7732740-i7", "14-robolectric-10818077-i7", "17-robolectric-16653203-i7").map { version ->
    configurations.detachedConfiguration(
        dependencies.create("org.robolectric:android-all-instrumented:$version@jar")
    )
}
val sdkDirectory = layout.buildDirectory.dir("robolectric-sdks")
val prepareRobolectricSdks = tasks.register<Sync>("prepareRobolectricSdks") {
    from(robolectricSdks)
    into(sdkDirectory)
}
tasks.withType<Test>().configureEach {
    dependsOn(prepareRobolectricSdks)
    inputs.files(robolectricSdks).withPropertyName("robolectricSdks").withPathSensitivity(PathSensitivity.NAME_ONLY)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", sdkDirectory.get().asFile.absolutePath)
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.mockwebserver)
}

chaquopy {
    defaultConfig {
        version = "3.11"
        pip {
            install("-r", "requirements.txt")
        }
    }
}
