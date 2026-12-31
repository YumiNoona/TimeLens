plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "timelens.personal"
    compileSdk = 36
    sourceSets["main"].res.srcDir("../brand/res")
    defaultConfig {
        applicationId = "com.veilafk.timelens.personal"
        minSdk = 29
        targetSdk = 36
        versionCode = 80724
        versionName = "4.2.0"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    // Newer Core needs compile SDK 37 and AGP 9.1.
    //noinspection GradleDependency
    implementation("androidx.core:core-ktx:1.17.0")
    implementation(platform("androidx.compose:compose-bom:${project.property("composeBom")}"))
    implementation("androidx.activity:activity-compose:${project.property("activityCompose")}")
    implementation("androidx.compose.material3:material3")
}
