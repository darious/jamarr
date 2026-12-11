import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import groovy.json.JsonSlurper
import java.util.zip.ZipFile

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("com.android.library") version "9.5.3" apply false
    id("com.android.test") version "9.5.3" apply false
    id("androidx.baselineprofile") version "1.5.0" apply false
    id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0" apply false
    id("com.google.devtools.ksp") version "2.3.15" apply false
}

/**
 * Day-one compilation for sideloaded installs. Android 12 installs an APK as `verify` and only compiles the shipped
 * Baseline Profile in its idle dexopt job (a night later). A dex metadata file (`.dm`: a zip of `primary.prof` +
 * `primary.profm`) installed in the same session as the APK makes ART compile `speed-profile` at install
 * (reason `install-dm`). AGP already writes one per API range beside the APK (`baselineProfiles/<n>/<apk>.dm`, listed
 * in output-metadata.json); this copies the one for API 31+ (profile format 015) to `<apk-name>.dm` next to the APK,
 * after checking it belongs to that APK (same `.profm` as the APK's `assets/dexopt/baseline.profm`).
 * Devices below API 31 need format 010: the updater and tv/deploy-tv.sh leave the .dm out there.
 */
abstract class DexMetadataTask : DefaultTask() {
    /** The APK artifact directory (APK, output-metadata.json, baselineProfiles/). */
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val apkFiles: ConfigurableFileCollection

    @get:Internal abstract val apkDir: DirectoryProperty

    @get:OutputFile abstract val dm: RegularFileProperty

    @TaskAction
    fun copy() {
        val dir = apkDir.get().asFile
        val meta = JsonSlurper().parse(dir.resolve("output-metadata.json")) as Map<*, *>
        val apkName = ((meta["elements"] as List<*>).single() as Map<*, *>)["outputFile"] as String
        val out = dm.get().asFile
        // The .dm keeps the variant's name (tv-release.dm) whether or not the APK is signed here
        // (tv-release-unsigned.apk without a key); the profm check below ties it to this APK.
        val profiles = (meta["baselineProfiles"] as? List<*>)?.map { it as Map<*, *> }
            ?: error("AGP wrote no dex metadata for $apkName (no baseline profile?)")
        val current = profiles.singleOrNull { (it["maxApi"] as Number).toInt() == Int.MAX_VALUE }
            ?: error("no dex metadata for current Android versions in $profiles")
        val minApi = (current["minApi"] as Number).toInt()
        check(minApi == 31) { "AGP's dex metadata now starts at API $minApi: update the updater and deploy-tv.sh (31)" }
        val source = dir.resolve((current["baselineProfiles"] as List<*>).single() as String)
        ZipFile(source).use { zip ->
            val prof = zip.getEntry("primary.prof")?.let { e -> zip.getInputStream(e).use { it.readNBytes(8) } }
            check(prof != null && String(prof, Charsets.ISO_8859_1) == "pro\u0000015\u0000") {
                "$source: no primary.prof in ART's API 31+ format (015)"
            }
            val profm = zip.getEntry("primary.profm")?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
            val apkProfm = ZipFile(dir.resolve(apkName)).use { apk ->
                apk.getEntry("assets/dexopt/baseline.profm")?.let { e -> apk.getInputStream(e).use { it.readBytes() } }
            }
            check(profm != null && apkProfm != null && profm.contentEquals(apkProfm)) {
                "$source doesn't match $apkName (primary.profm != assets/dexopt/baseline.profm)"
            }
        }
        source.copyTo(out, overwrite = true)
        logger.lifecycle("dex metadata (API $minApi+): $out")
    }
}

// Only the TV app ships a Baseline Profile (the phone app has none, so its release has no .dm to copy).
project(":tv") {
    pluginManager.withPlugin("com.android.application") {
        val components = extensions.getByType(ApplicationAndroidComponentsExtension::class.java)
        components.onVariants(components.selector().withBuildType("release")) { variant ->
            val apkDir = variant.artifacts.get(SingleArtifact.APK)
            val task = tasks.register("${variant.name}DexMetadata", DexMetadataTask::class.java) {
                this.apkDir.set(apkDir)
                apkFiles.from(apkDir.map { d -> d.asFileTree.matching { include("*.apk", "output-metadata.json", "baselineProfiles/**") } })
                dm.set(apkDir.map { d -> d.file("${project.name}-${variant.name}.dm") })
            }
            val assemble = "assemble${variant.name.replaceFirstChar(Char::uppercase)}"
            tasks.matching { it.name == assemble }.configureEach { dependsOn(task) }
        }
    }
}
