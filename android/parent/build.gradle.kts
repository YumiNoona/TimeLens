import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val releaseSigning = Properties()
val signingFile = rootProject.file("signing.properties")
if (signingFile.exists()) signingFile.inputStream().use { releaseSigning.load(it) }
android {
    namespace = "family.parent"
    compileSdk = 36
    sourceSets["main"].res.srcDir("../brand/res")
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        applicationId = "com.veilafk.timelens.parent"
        minSdk = 29
        targetSdk = 36
        versionCode = 40203
        versionName = "4.2.3"
    }
    sourceSets["main"].java.srcDir("../family/src/main/java")
    sourceSets["main"].java.srcDir("../common-ui")
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        if(signingFile.exists()) create("localRelease") {
            storeFile = rootProject.file("app").resolve(releaseSigning.getProperty("storeFile"))
            storePassword = releaseSigning.getProperty("storePassword")
            keyAlias = releaseSigning.getProperty("keyAlias")
            keyPassword = releaseSigning.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            if (signingFile.exists()) signingConfig = signingConfigs.getByName("localRelease")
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
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:${project.property("composeBom")}"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation(platform("androidx.compose:compose-bom:${project.property("composeBom")}"))
    implementation("androidx.activity:activity-compose:${project.property("activityCompose")}")
    implementation("androidx.compose.material3:material3")
}
