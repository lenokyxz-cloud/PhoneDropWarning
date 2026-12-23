import com.android.build.api.artifact.SingleArtifact
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.phonedropwarning"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.phonedropwarning"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        versionName = "0.3.5"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    testImplementation("junit:junit:4.13.2")
}

// Check the merged manifest, including dependencies, before packaging any variant.
abstract class CheckPrivacyManifest : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val source: RegularFileProperty
    @get:OutputFile abstract val checked: RegularFileProperty

    @TaskAction fun verify() {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val input = source.get().asFile
        val document = factory.newDocumentBuilder().parse(input)
        fun Element.androidAttr(key: String) = getAttributeNS("http://schemas.android.com/apk/res/android", key)
        val localPermission = document.documentElement.getAttribute("package") +
            ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        val allowed = setOf(
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.USE_FULL_SCREEN_INTENT",
        )
        val nodes = document.getElementsByTagName("*")
        val elements = (0 until nodes.length).map { nodes.item(it) as Element }
        val localSignatureOnly = elements.any {
            it.tagName == "permission" && it.androidAttr("name") == localPermission &&
                it.androidAttr("protectionLevel") == "signature"
        }
        for (element in elements.filter { it.tagName.startsWith("uses-permission") }) {
            val permission = element.androidAttr("name")
            check(permission in allowed || (permission == localPermission && localSignatureOnly)) {
                "Permission outside the privacy allowlist: $permission"
            }
        }
        val app = elements.single { it.tagName == "application" }
        check(app.androidAttr("allowBackup") == "false" && app.androidAttr("fullBackupContent") == "false"
            && app.androidAttr("dataExtractionRules") == "@xml/data_extraction_rules") {
            "Backup exclusions must remain enabled"
        }
        input.copyTo(checked.get().asFile, overwrite = true)
    }
}

androidComponents.onVariants { variant ->
    val guard = tasks.register<CheckPrivacyManifest>("check" + variant.name.replaceFirstChar { it.uppercase() } + "Privacy")
    variant.artifacts.use(guard)
        .wiredWithFiles(CheckPrivacyManifest::source, CheckPrivacyManifest::checked)
        .toTransform(SingleArtifact.MERGED_MANIFEST)
}

// Opt in to the larger JVM Android runtime only for local UI tests.
if (providers.gradleProperty("screenTests").isPresent) {
    android.sourceSets.getByName("test").java.srcDir("src/screenTest/java")
    android.testOptions.unitTests.isIncludeAndroidResources = true
    val androidRuntime by configurations.creating { isTransitive = false }
    dependencies {
        testImplementation("org.robolectric:robolectric:4.16.1")
        testImplementation("androidx.compose.ui:ui-test-junit4")
        androidRuntime("org.robolectric:android-all-instrumented:16-robolectric-13921718-i7")
    }
    tasks.withType<Test>().configureEach {
        inputs.files(androidRuntime)
        maxHeapSize = "1536m"
        if (providers.gradleProperty("previewScreens").isPresent) {
            systemProperty("screen.previews", layout.buildDirectory.dir("previews").get().asFile.absolutePath)
            outputs.dir(layout.buildDirectory.dir("previews"))
        }
        doFirst {
            val framework = androidRuntime.singleFile
            // Robolectric 4.16's native loader treats URL-encoded spaces as literal %20.
            val dir = if (' ' in framework.path) {
                val scratch = Files.createTempDirectory("drop-android-").toFile()
                scratch.deleteOnExit()
                framework.copyTo(scratch.resolve(framework.name)).deleteOnExit()
                scratch
            } else framework.parentFile
            systemProperty("robolectric.dependency.dir", dir.absolutePath)
        }
    }
}
