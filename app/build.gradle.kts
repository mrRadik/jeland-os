import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}
val jePlayMock = providers.gradleProperty("jePlayMock").orNull == "true"
if (jePlayMock) layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("jePlayMockClient"))
android {
    val releaseProperties=Properties()
    val releasePropertiesFile=rootProject.file(".local/signing/keystore.properties")
    if(releasePropertiesFile.isFile)releasePropertiesFile.inputStream().use {releaseProperties.load(it)}
    if(releaseProperties.isNotEmpty())signingConfigs.create("production") {
        storeFile=rootProject.file(releaseProperties.getProperty("storeFile"))
        storePassword=releaseProperties.getProperty("storePassword")
        keyAlias=releaseProperties.getProperty("keyAlias")
        keyPassword=releaseProperties.getProperty("keyPassword")
    }
    namespace = "ru.jeland.os"
    compileSdk = 36
    defaultConfig {
        applicationId = "ru.jeland.os"
        minSdk = 30
        targetSdk = 35
        versionCode = 157
        versionName = "1.4.10"
        providers.gradleProperty("releaseVersionCode").orNull?.let { versionCode = it.toInt().also { code -> require(code > 0) } }
        providers.gradleProperty("releaseVersionName").orNull?.let { versionName = it }
        // Native ARM64 on the HU, native x86_64 in BlueStacks (no ARM GL bridge).
        ndk { abiFilters += if(providers.gradleProperty("localDemoAbi").orNull=="x86_64")listOf("x86_64")else listOf("arm64-v8a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    testBuildType=providers.gradleProperty("testBuildType").getOrElse("debug")
    buildTypes {
        getByName("debug") {
            buildConfigField("boolean", "DEMO_FEATURES", "true")
            buildConfigField("boolean", "JEPLAY_MOCK", jePlayMock.toString())
            buildConfigField("boolean", "LOCAL_DEMO", (jePlayMock || providers.gradleProperty("localDemo").orNull == "true").toString())
            if (jePlayMock) applicationIdSuffix = ".jeplaytest"
            // Explicit local build can replace our release in the emulator without losing its maps.
            if(!jePlayMock&&providers.gradleProperty("localDemo").getOrElse("false")=="true"&&releaseProperties.isNotEmpty()) {
                signingConfig=signingConfigs.getByName("production")
            }
        }
        getByName("release") {
            buildConfigField("boolean", "JEPLAY_MOCK", "false")
            buildConfigField("boolean", "DEMO_FEATURES", "false")
            buildConfigField("boolean", "LOCAL_DEMO", "false")
            if(releaseProperties.isNotEmpty())signingConfig=signingConfigs.getByName("production")
        }
    }
    if (jePlayMock) sourceSets["debug"].manifest.srcFile("src/jePlayMock/AndroidManifest.xml")
    sourceSets["androidTest"].assets.srcDir("schemas")
    // Preserve the previous model on disk, but no longer ship it in the application.
    androidResources {
        ignoreAssetsPattern = "supertonic-3-int8"
        // CoMaps uses random access into assets in the APK.
        noCompress += listOf("txt","bin","html","png","json","mwm","ttf","sdf","ui","config","csv","spv","obj")
    }
    compileOptions { isCoreLibraryDesugaringEnabled = true; sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}") }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
kapt {arguments {arg("room.schemaLocation","$projectDir/schemas")}}
dependencies {
    implementation(files("libs/commons-net-3.13.0.jar", "libs/commons-io-2.21.0.jar"))
    implementation(project(":comaps-sdk"))
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    kapt("org.jetbrains.kotlin:kotlin-metadata-jvm:2.3.20")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    kapt("androidx.room:room-compiler:2.7.2")
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
