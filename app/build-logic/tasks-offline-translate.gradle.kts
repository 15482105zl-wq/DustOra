import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

// libcytranslate.so (offline translation engine: slimt + tools/offline_translate/cytranslate.cc), built by
// tools/offline_translate/build-android.sh and bundled prebuilt like libCyAzooKey.so. Only arm64-v8a and x86_64:
// on other CPUs the library is absent and the translate plugin reports offline translation as unsupported.
// The models themselves are not bundled; they are downloaded from the market (translate-zh-en, translate-en-zh).
//
// The library is vendored in the repo at tools/offline_translate/prebuilt/<abi>/libcytranslate.so and used
// first when its SHA-256 matches the map below (rebuilt 2026-12-10 with NDK 29.0.14206865; hashes differ from
// the upstream release build, so the map must be updated whenever the vendored copy is rebuilt). Other local
// copies are also accepted: <dir>/<abi>/libcytranslate.so or <dir>/libcytranslate-<hash8>-<abi>.so, with <dir>
// from -Pcyime.translateLibDir, CYIME_TRANSLATE_LIB_DIR or .codex-artifacts/offline-translate/libs.
// Download from Release `models` / ModelScope is only a fallback. A missing library fails the build for
// every build type (debug included): silently shipping without offline translation hid the 404 for months.
// Empty map = no library yet: the APK builds without it (offline translation unsupported everywhere).
val offlineTranslateLibraryHashes = mapOf<String, String>(
    "arm64-v8a" to "4b4dac7ab419d4c0f36fedc87be913f342d8ff77c030e47dec31aa9e306713b0",
    "x86_64" to "031696ba3eefa398338ba6ebcadf19bd79deb0382fcfcde2ca865ed11bb26a94",
)
val offlineTranslateLibraryRoot = layout.buildDirectory.dir("generated/translate-jniLibs")
fun offlineTranslateSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
fun offlineTranslateDownload(url: String, target: File, what: String) {
    check(!gradle.startParameter.isOffline) { "Missing $what; run the build once online." }
    logger.lifecycle("Downloading $what: $url")
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    connection.connectTimeout = 30_000
    connection.readTimeout = 600_000
    try {
        check(connection.responseCode == 200) { "$what HTTP ${connection.responseCode}: $url" }
        connection.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
    } finally {
        connection.disconnect()
    }
}
val prepareOfflineTranslateLibraries by tasks.registering {
    group = "build setup"
    description = "Fetch and verify the prebuilt offline translation libraries"
    inputs.property("checksums", offlineTranslateLibraryHashes)
    val targetRoot = offlineTranslateLibraryRoot.get().asFile
    val libraries = offlineTranslateLibraryHashes.mapValues { (abi, _) -> File(targetRoot, "$abi/libcytranslate.so") }
    val localDirs = listOf(rootProject.file("tools/offline_translate/prebuilt")) +
        listOfNotNull(providers.gradleProperty("cyime.translateLibDir").orNull,
        providers.environmentVariable("CYIME_TRANSLATE_LIB_DIR").orNull).map { File(it) } +
        rootProject.file(".codex-artifacts/offline-translate/libs")
    outputs.dir(targetRoot)
    outputs.upToDateWhen {
        offlineTranslateLibraryHashes.all { (abi, hash) -> libraries.getValue(abi).let { it.isFile && offlineTranslateSha256(it) == hash } }
    }
    doLast {
        // A library no longer listed (ABI dropped, map emptied) must not stay in the APK.
        targetRoot.listFiles()?.filter { it.isDirectory && it.name !in offlineTranslateLibraryHashes }?.forEach { it.deleteRecursively() }
        offlineTranslateLibraryHashes.forEach { (abi, hash) ->
            val target = libraries.getValue(abi)
            if (target.isFile && offlineTranslateSha256(target) == hash) return@forEach
            target.parentFile.mkdirs()
            val name = "libcytranslate-${hash.take(8)}-$abi.so"
            val local = localDirs.flatMap { listOf(File(it, "$abi/libcytranslate.so"), File(it, name)) }
                .firstOrNull { it.isFile && offlineTranslateSha256(it) == hash }
            if (local != null) {
                logger.lifecycle("Using local offline translation library $abi: $local")
                local.copyTo(target, overwrite = true)
                return@forEach
            }
            val pending = File(target.parentFile, "$name.download")
            try {
                val urls = listOf("https://github.com/Cyletix/CyIME/releases/download/models/$name",
                    "https://www.modelscope.cn/models/Cyletix/cyime-model/resolve/master/models/translate/$name")
                val fetched = urls.any { url ->
                    runCatching { offlineTranslateDownload(url, pending, "offline translation library $abi") }.isSuccess &&
                        offlineTranslateSha256(pending) == hash
                }
                if (!fetched) {
                    // No local copy and no download: fail every build type, debug included. The old
                    // release-only check let debug APKs ship silently without offline translation
                    // (GitHub #377) and hid the 404 on both download URLs for months.
                    error("offline translation library $abi unavailable or SHA-256 mismatch: $name " +
                        "(vendored copy: tools/offline_translate/prebuilt/$abi/libcytranslate.so; " +
                        "rebuild it with tools/offline_translate/build-android.sh and update the hash map)")
                }
                java.nio.file.Files.move(pending.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } finally {
                pending.delete()
            }
        }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(prepareOfflineTranslateLibraries) }
