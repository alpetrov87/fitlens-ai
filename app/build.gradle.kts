plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.fitlens.ai"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.fitlens.ai"
        minSdk = 26
        targetSdk = 35
        versionCode = System.getenv("FITLENS_VERSION_CODE")?.toInt() ?: 1214
        versionName = "0.27.0"
        val workoutGateway = providers.gradleProperty("fitlensWorkoutGateway").orElse("").get()
        require(workoutGateway.isEmpty() || workoutGateway.matches(Regex("https://[a-zA-Z0-9.:-]+/[a-zA-Z0-9/_-]+"))) {
            "fitlensWorkoutGateway must be an HTTPS URL with a path."
        }
        resValue("string", "fitlens_workout_gateway", workoutGateway)
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    val persistentKey = System.getenv("FITLENS_KEYSTORE_PATH")
    if (!persistentKey.isNullOrBlank()) {
        signingConfigs.getByName("debug") {
            storeFile = file(persistentKey)
            storePassword = requireNotNull(System.getenv("FITLENS_KEYSTORE_PASSWORD"))
            keyAlias = requireNotNull(System.getenv("FITLENS_KEY_ALIAS"))
            keyPassword = requireNotNull(System.getenv("FITLENS_KEY_PASSWORD"))
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.google.code.gson:gson:2.11.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.nimbusds:nimbus-jose-jwt:10.9")
    implementation("org.jsoup:jsoup:1.18.3")
    testImplementation("com.garmin:fit:21.223.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
