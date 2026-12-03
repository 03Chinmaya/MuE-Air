import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.mue.core.providers"
    compileSdk = 35

    val localProps = Properties()
    val localPropsFile = rootProject.file("local.properties")
    if (localPropsFile.exists()) {
        localProps.load(localPropsFile.inputStream())
    }
    val jamendoClientId = localProps.getProperty("JAMENDO_CLIENT_ID") ?: "mue_client"
    val innertubeApiKey = (
        localProps.getProperty("INNERTUBE_API_KEY")
            ?: (project.findProperty("INNERTUBE_API_KEY") as? String)
            ?: System.getenv("INNERTUBE_API_KEY")
            ?: ""
        ).trim().replace("\"", "\\\"")

    defaultConfig {
        minSdk = 26
        buildConfigField("String", "JAMENDO_CLIENT_ID", "\"$jamendoClientId\"")
        buildConfigField("String", "INNERTUBE_API_KEY", "\"$innertubeApiKey\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    api(project(":core:providerchain"))
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    implementation(project(":core:network"))
    implementation(libs.ktor.client.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test> {
    useJUnitPlatform()
}
