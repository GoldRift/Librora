import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.roborazzi)
}

// Deterministic seed-extension packaging: extensions/<id>/{manifest.json,main.js}
// at repo root -> generated seed-assets/seed-extensions/<id>.zip + index.json.
val seedExtensionsRoot = rootProject.file("extensions")
val seedAssetsRoot = layout.buildDirectory.dir("generated/seed-assets")
val seedExtensionsDir = layout.buildDirectory.dir("generated/seed-assets/seed-extensions")

abstract class PackageSeedExtensionsTask : DefaultTask() {
    @get:org.gradle.api.tasks.Input
    abstract val extensionsRootPath: org.gradle.api.provider.Property<String>

    @get:OutputDirectory
    abstract val outputRoot: DirectoryProperty

    @TaskAction
    fun packageExtensions() {
        val root = File(extensionsRootPath.get())
        val outDir = outputRoot.get().asFile.resolve("seed-extensions")
        outDir.deleteRecursively()
        outDir.mkdirs()

        fun jsonEscape(value: String): String = buildString {
            for (c in value) {
                if (c == '"' || c.code == 92) append(92.toChar())
                append(c)
            }
        }

        val sourceDirs = if (root.isDirectory) {
            root.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }
        } else {
            emptyList()
        }

        val fixedEntryTime = 1577836800000L // 2020-01-01T00:00:00Z, fixed for byte-identical ZIPs
        val entries = mutableListOf<Triple<String, String, Long>>()

        for (dir in sourceDirs) {
            val manifest = File(dir, "manifest.json")
            val mainJs = File(dir, "main.js")
            val missing = mutableListOf<String>()
            if (!manifest.isFile) missing.add("manifest.json")
            if (!mainJs.isFile) missing.add("main.js")
            if (missing.isNotEmpty()) {
                throw org.gradle.api.GradleException(
                    "Seed extension '${dir.name}' is missing required file(s): ${missing.joinToString(", ")} " +
                        "(expected extensions/${dir.name}/manifest.json and extensions/${dir.name}/main.js)"
                )
            }

            val zipFile = File(outDir, "${dir.name}.zip")
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                zos.setLevel(Deflater.BEST_COMPRESSION)
                listOf(manifest, mainJs).sortedBy { it.name }.forEach { file ->
                    val entry = ZipEntry(file.name)
                    entry.method = ZipEntry.DEFLATED
                    entry.time = fixedEntryTime
                    zos.putNextEntry(entry)
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }

            val sha256 = MessageDigest.getInstance("SHA-256")
                .digest(zipFile.readBytes())
                .joinToString("") { "%02x".format(it) }
            entries.add(Triple(dir.name, sha256, zipFile.length()))
        }

        val indexJson = buildString {
            append("{\"sources\":[")
            entries.forEachIndexed { index, (id, sha256, size) ->
                if (index > 0) append(",")
                append("{\"id\":\"" + "${jsonEscape(id)}" + "\",\"file\":\"" + "${jsonEscape("$id.zip")}" + "\",\"sha256\":\"" + "$sha256" + "\",\"size\":" + "$size}")
            }
            append("]}")
        }
        File(outDir, "index.json").writeText(indexJson + "\n")
    }
}

val packageSeedExtensions = tasks.register<PackageSeedExtensionsTask>("packageSeedExtensions") {
    description = "Package repo-root extensions/ source dirs into deterministic seed ZIPs and index.json."
    extensionsRootPath.set(seedExtensionsRoot.absolutePath)
    outputRoot.set(seedAssetsRoot)
    inputs.files(fileTree(seedExtensionsRoot))
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(packageSeedExtensions)
}

// Debug loop for extension JS: push extensions/ to the device app folder the debug build
// loads at startup (DevExtensionLoader), then relaunch. No signing or publishing involved.
abstract class PushDevExtensionsTask : DefaultTask() {
    @get:org.gradle.api.tasks.Input
    abstract val extensionsRootPath: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val applicationId: org.gradle.api.provider.Property<String>

    @TaskAction
    fun pushExtensions() {
        val applicationIdValue = applicationId.get()
        val extensionsRoot = extensionsRootPath.get()
        val deviceFiles = "/sdcard/Android/data/$applicationIdValue/files"
        val deviceRoot = "$deviceFiles/extensions-dev"
        val deviceTmp = "$deviceFiles/extensions-dev-tmp"

        fun adb(vararg args: String): String {
            val process = ProcessBuilder("adb", *args).redirectErrorStream(true).start()
            val output = process.inputStream.readBytes().toString(Charsets.UTF_8).trim()
            val exitCode = process.waitFor()
            if (exitCode != 0) {
                throw org.gradle.api.GradleException(
                    "adb " + args.joinToString(" ") + " failed (exit " + exitCode + "): " + output + "\n" +
                        "Connect a device or emulator with USB debugging, and install the debug build first.",
                )
            }
            return output
        }

        adb("shell", "rm", "-rf", deviceRoot, deviceTmp)
        adb("push", extensionsRoot, deviceTmp)
        adb("shell", "mv", deviceTmp, deviceRoot)
        adb("shell", "am", "force-stop", applicationIdValue)
        adb("shell", "monkey", "-p", applicationIdValue, "-c", "android.intent.category.LAUNCHER", "1")
        println("Pushed " + extensionsRoot + " to " + deviceRoot + " and relaunched " + applicationIdValue + ".")
    }
}

tasks.register<PushDevExtensionsTask>("pushDevExtensions") {
    description = "Push extensions/ to a connected device's Librora dev folder and relaunch the app (debug loop, no publishing)."
    group = "development"
    extensionsRootPath.set(seedExtensionsRoot.absolutePath)
    applicationId.set("com.goldrift.librora")
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    dependsOn(packageSeedExtensions)
    systemProperty("seedExtensions.dir", seedExtensionsDir.get().asFile.absolutePath)
}

android {
    namespace = "com.goldrift.librora"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.goldrift.librora"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
    sourceSets {
        getByName("main") {
            assets.directories.add(seedAssetsRoot.get().asFile.absolutePath)
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.gson)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.quickjs.android)
    ksp(libs.androidx.room.compiler)
    implementation(libs.hilt.android)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.hilt.compiler)
    ksp(libs.androidx.hilt.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.quickjs.jvm)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}