import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension

plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
}

// Keep validation APKs separate from installable production files.
subprojects {
    val module = project.name
    pluginManager.withPlugin("com.android.application") {
        val product = when (module) {
            "app" -> "TimeLens-Android"
            "parent" -> "TimeJudge"
            "play" -> "TimeLens-Personal"
            else -> return@withPlugin
        }
        val output = rootProject.layout.projectDirectory.dir("../release")
        extensions.getByType<ApplicationAndroidComponentsExtension>().onVariants { variant ->
            val variantName = variant.name
            val suffix = variantName.replaceFirstChar { it.uppercase() }
            val apk = variant.artifacts.get(SingleArtifact.APK)
            val stage = tasks.register<Copy>("stage" + suffix + "Apk") {
                from(apk) { include("*.apk") }
                into(output)
                rename { file ->
                    val build = if (variantName == "release") "" else "-$variantName"
                    val signing = if (file.endsWith("-unsigned.apk")) "-unsigned" else ""
                    "$product$build$signing.apk"
                }
            }
            tasks.matching { it.name == "assemble$suffix" }.configureEach { dependsOn(stage) }
        }
    }
}
