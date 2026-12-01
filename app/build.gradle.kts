plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    id("com.google.gms.google-services")
    id("kotlin-kapt")

}

android {
    namespace = "com.example.bookingregister"
    compileSdk = 36

    // Keep standalone Finance DEV instrumentation independent of Booking Register.
    testBuildType = if (providers.gradleProperty("financeDevAndroidTest").isPresent) {
        "financeDev"
    } else {
        "debug"
    }

    defaultConfig {
        applicationId = "com.bookingregister.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 20
        versionName = "1.0.19-recovery-test"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
    kapt {
        correctErrorTypes = true
        arguments {
            arg("room.schemaLocation", "$projectDir/schemas")
            arg("room.incremental", "true")
        }
    }
    buildTypes {
        create("staging") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".staging"
            versionNameSuffix = "-staging-finance-1.1"
        }
        create("financeDev") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".finance.dev"
            versionNameSuffix = "-finance-dev"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
        }
    }

    // Embed the same Finance screens and resources only in the isolated staging APK.
    // Do not merge Finance DEV's standalone launcher/Application/INTERNET manifest.
    sourceSets["staging"].java.srcDir("src/financeDev/java")
    sourceSets["staging"].res.srcDir("src/financeDev/res")
    sourceSets["staging"].assets.srcDir("src/financeDev/assets")
    sourceSets["testStaging"].java.srcDir("src/testFinanceDev/java")

    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            System.getenv("ROBOLECTRIC_TEST_HOME")?.takeIf(String::isNotBlank)?.let { home ->
                it.systemProperty("user.home", home)
            }
        }
    }
}

dependencies {
    add("financeDevImplementation", project(":finance-domain"))
    add("stagingImplementation", project(":finance-domain"))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")

    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.8.4")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    kapt("androidx.room:room-compiler:2.7.2")

    implementation(platform("com.google.firebase:firebase-bom:33.2.0"))
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-firestore-ktx")
    implementation("com.google.firebase:firebase-functions-ktx")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    implementation("com.google.code.gson:gson:2.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.17")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.room:room-testing:2.7.2")
}


