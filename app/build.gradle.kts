plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.cosmod.launcherglass"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.cosmod.launcherglass"
        minSdk = 31
        targetSdk = 35
        versionCode = 609
        versionName = "0.3.11"
        buildConfigField("boolean", "STARTUP_DIAGNOSTICS", "false")
    }

    signingConfigs {
        if (file("debug.keystore").isFile) create("release") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        create("diagnostic") {
            initWith(getByName("release"))
            matchingFallbacks.add("release")
            versionNameSuffix = "-diagnostic"
            buildConfigField("boolean", "STARTUP_DIAGNOSTICS", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        dex.useLegacyPackaging = true
    }

    androidResources {
        // LSPosed and the launcher can hold code and resources from different APK versions.
        noCompress += "ogg"
        additionalParameters.addAll(listOf("--stable-ids", file("stable-resource-ids.txt").absolutePath))
    }

    lint {
        lintConfig = file("lint.xml")
        abortOnError = true
        checkReleaseBuilds = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    compileOnly(files("libs/libxposed-api-102.0.0.jar"))
    testImplementation(files("libs/libxposed-api-102.0.0.jar"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.navigationevent:navigationevent:1.1.2")
    implementation("androidx.navigationevent:navigationevent-compose:1.1.2")
    implementation("com.google.android.material:material:1.12.0")
    implementation(project(":coui"))
}

val releaseOutputDir = rootProject.layout.projectDirectory.dir("releases")

val exportReleaseApk = tasks.register<Copy>("exportReleaseApk") {
    val vName = android.defaultConfig.versionName ?: "0.0.0"
    from(layout.buildDirectory.file("outputs/apk/release/app-release.apk"))
    into(releaseOutputDir)
    rename { "CherryPick_Icons_v${vName}.apk" }
}

val exportDiagnosticApk = tasks.register<Copy>("exportDiagnosticApk") {
    val vName = android.defaultConfig.versionName ?: "0.0.0"
    from(layout.buildDirectory.file("outputs/apk/diagnostic/app-diagnostic.apk"))
    into(releaseOutputDir)
    rename { "CherryPick_Icons_v${vName}-diagnostic.apk" }
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
    finalizedBy(exportReleaseApk)
}
tasks.matching { it.name == "assembleDiagnostic" }.configureEach {
    finalizedBy(exportDiagnosticApk)
}
