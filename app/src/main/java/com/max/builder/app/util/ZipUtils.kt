package com.max.builder.app.util

import android.content.Context
import android.net.Uri
import com.max.builder.app.model.ProjectInfo
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/** Directories we never push to GitHub: build output, caches, IDE and local config. */
private val EXCLUDED_DIR_NAMES = setOf(".gradle", ".idea", "build", "out", ".git", "__MACOSX", "node_modules", ".cxx")
private val EXCLUDED_FILE_NAMES = setOf("local.properties", ".DS_Store")

/** One file that will be pushed to the build repository. */
class UploadFile(val path: String, val file: File) {
    val isExecutable: Boolean get() = path == "gradlew" || path.endsWith(".sh")

    /** Returns the file's text if it is valid UTF-8 without NUL bytes, otherwise null (binary). */
    fun readTextOrNull(): String? {
        val bytes = file.readBytes()
        if (bytes.isEmpty() || bytes.any { it == 0.toByte() }) return null
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: Exception) {
            null
        }
    }
}

object ZipUtils {

    /** Extracts a project ZIP picked by the user into [destDir] and returns a summary. */
    fun extractProjectZip(context: Context, uri: Uri, destDir: File): ProjectInfo {
        destDir.deleteRecursively()
        destDir.mkdirs()
        val destCanonical = destDir.canonicalPath

        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Could not open the selected file" }
            ZipInputStream(input).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    val name = entry.name.replace('\\', '/')
                    if (!entry.isDirectory && !isExcluded(name)) {
                        val outFile = File(destDir, name)
                        // Zip-slip protection
                        if (outFile.canonicalPath.startsWith(destCanonical + File.separator)) {
                            outFile.parentFile?.mkdirs()
                            outFile.outputStream().use { out -> zis.copyTo(out) }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        val root = resolveProjectRoot(destDir)
        val files = collectUploadableFiles(root)
        require(files.isNotEmpty()) { "The ZIP is empty" }
        require(
            File(root, "settings.gradle").exists() || File(root, "settings.gradle.kts").exists() ||
                File(root, "build.gradle").exists() || File(root, "build.gradle.kts").exists()
        ) { "This does not look like an Android/Gradle project (no settings.gradle or build.gradle found)" }

        val modules = ProjectDetector.findApplicationModules(root)
        val module = modules.firstOrNull { it == ":app" } ?: modules.firstOrNull()
        val agp = ProjectDetector.detectAgp(root)
        val wrapperJar = File(root, "gradle/wrapper/gradle-wrapper.jar").exists()
        val gradle = ProjectDetector.detectGradle(root, agp)
        val language = if (files.any { it.path.endsWith(".kt") }) "Kotlin" else "Java"

        return ProjectInfo(
            name = root.name.ifBlank { "project" },
            language = language,
            module = module ?: ":app",
            gradleVersion = gradle,
            agpVersion = agp ?: "unknown",
            fileCount = files.size,
            sizeBytes = files.sumOf { it.file.length() },
            rootDir = root.absolutePath,
            hasWrapperJar = wrapperJar,
            moduleFound = module != null
        )
    }

    /** The real project root is the shallowest folder that has a settings.gradle(.kts). */
    private fun resolveProjectRoot(destDir: File): File {
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.add(destDir to 0)
        var fallback: File? = null
        while (queue.isNotEmpty()) {
            val (dir, depth) = queue.removeFirst()
            if (File(dir, "settings.gradle").exists() || File(dir, "settings.gradle.kts").exists()) return dir
            if (fallback == null && (File(dir, "build.gradle").exists() || File(dir, "build.gradle.kts").exists())) fallback = dir
            if (depth < 4) {
                dir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach { queue.add(it to depth + 1) }
            }
        }
        if (fallback != null) return fallback
        val children = destDir.listFiles() ?: return destDir
        return if (children.size == 1 && children[0].isDirectory) children[0] else destDir
    }

    /**
     * Skips Gradle output and caches, but never source folders: a directory called "build"
     * (or "out") below a "src" folder is a normal package name and must be uploaded.
     */
    private fun isExcluded(entryPath: String): Boolean {
        val parts = entryPath.split('/')
        var insideSrc = false
        for (i in 0 until parts.size - 1) {
            val part = parts[i]
            if (part == "src") insideSrc = true
            if (part in EXCLUDED_DIR_NAMES && !(insideSrc && (part == "build" || part == "out"))) return true
        }
        return parts.last() in EXCLUDED_FILE_NAMES
    }

    /** Walks [root] and returns every file that should be pushed to GitHub. */
    fun collectUploadableFiles(root: File): List<UploadFile> {
        return root.walkTopDown()
            .filter { it.isFile }
            .map { it to it.relativeTo(root).path.replace(File.separatorChar, '/') }
            .filter { (_, rel) -> !isExcluded(rel) }
            // The app always supplies its own workflow, so the project's own ones are dropped.
            .filter { (_, rel) -> !rel.startsWith(".github/workflows/") }
            .filter { (f, _) -> f.length() < 90L * 1024 * 1024 }
            .map { (f, rel) -> UploadFile(rel, f) }
            .toList()
    }

    /** Streams the largest .apk out of a downloaded GitHub artifact zip into [outputFile] (no big arrays in memory). */
    fun extractApkFromArtifactFile(zip: File, outputFile: File): Long {
        java.util.zip.ZipFile(zip).use { zf ->
            val best = zf.entries().asSequence()
                .filter { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }
                .maxByOrNull { it.size }
                ?: error("No .apk file found inside the build artifact")
            outputFile.parentFile?.mkdirs()
            zf.getInputStream(best).use { input -> outputFile.outputStream().use { out -> input.copyTo(out) } }
        }
        return outputFile.length()
    }
}

/** Reads settings/build files to work out modules, AGP and Gradle versions. */
object ProjectDetector {

    private fun buildFile(dir: File): File? =
        File(dir, "build.gradle.kts").takeIf { it.exists() } ?: File(dir, "build.gradle").takeIf { it.exists() }

    private fun settingsText(root: File): String =
        (File(root, "settings.gradle.kts").takeIf { it.exists() } ?: File(root, "settings.gradle").takeIf { it.exists() })
            ?.readText().orEmpty()

    private fun isApplicationModule(dir: File): Boolean {
        val text = buildFile(dir)?.readText() ?: return false
        return text.contains("com.android.application") ||
            Regex("""android\.application""").containsMatchIn(text) ||
            Regex("""plugins\.android\.application""").containsMatchIn(text)
    }

    /** Returns Gradle paths like ":app" for every module that applies the Android application plugin. */
    fun findApplicationModules(root: File): List<String> {
        val declared = LinkedHashSet<String>()
        val settings = settingsText(root)
        val quoted = Regex("""["']([^"']+)["']""")
        Regex("""include\s*\(([^)]*)\)""").findAll(settings).forEach { m ->
            quoted.findAll(m.groupValues[1]).forEach { declared.add(it.groupValues[1]) }
        }
        Regex("""(?m)^\s*include\s+([^\n(]+)""").findAll(settings).forEach { m ->
            quoted.findAll(m.groupValues[1]).forEach { declared.add(it.groupValues[1]) }
        }

        val result = mutableListOf<String>()
        for (path in declared) {
            val clean = path.trim().trimStart(':')
            if (clean.isBlank()) continue
            val dir = File(root, clean.replace(':', '/'))
            if (isApplicationModule(dir)) result.add(":" + clean)
        }
        if (result.isEmpty()) {
            if (isApplicationModule(root)) return listOf(":")
            root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.forEach { d ->
                if (isApplicationModule(d)) result.add(":" + d.name)
            }
        }
        return result
    }

    fun detectAgp(root: File): String? {
        val versionRegex = """([0-9][0-9A-Za-z.\-]*)"""
        // Version catalog
        root.walkTopDown().maxDepth(3).firstOrNull { it.name == "libs.versions.toml" }?.readText()?.let { toml ->
            Regex("""(?m)^\s*(?:agp|androidGradlePlugin|android-gradle-plugin|androidGradle)\s*=\s*"$versionRegex"""")
                .find(toml)?.let { return it.groupValues[1] }
            Regex("""com\.android\.(?:application|library)["']?\s*,?\s*version(?:\.ref)?\s*=\s*"$versionRegex"""")
                .find(toml)?.let { return it.groupValues[1] }
        }
        val files = root.walkTopDown().maxDepth(3)
            .filter { it.isFile && it.name in setOf("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts") }
        for (f in files) {
            val text = f.readText()
            Regex("""com\.android\.tools\.build:gradle:$versionRegex""").find(text)?.let { return it.groupValues[1] }
            Regex("""com\.android\.(?:application|library)["']\)?\s+version\s+["']$versionRegex["']""")
                .find(text)?.let { return it.groupValues[1] }
        }
        return null
    }

    /** Gradle version from the wrapper properties, or the one that matches the AGP version. */
    fun detectGradle(root: File, agp: String?): String {
        File(root, "gradle/wrapper/gradle-wrapper.properties").takeIf { it.exists() }?.readText()?.let { text ->
            Regex("""gradle-([0-9][0-9.]*(?:-(?:rc|milestone)-[0-9]+)?)-(?:bin|all)""").find(text)?.let { return it.groupValues[1] }
        }
        return gradleForAgp(agp)
    }

    fun gradleForAgp(agp: String?): String {
        val parts = agp?.split('.', '-')?.mapNotNull { it.toIntOrNull() } ?: return "8.9"
        val major = parts.getOrElse(0) { 8 }
        val minor = parts.getOrElse(1) { 0 }
        return when {
            major >= 9 -> "9.1.0"
            major == 8 && minor >= 12 -> "8.13"
            major == 8 && minor >= 9 -> "8.11.1"
            major == 8 && minor == 8 -> "8.10.2"
            major == 8 && minor == 7 -> "8.9"
            major == 8 && minor >= 5 -> "8.7"
            major == 8 && minor == 4 -> "8.6"
            major == 8 && minor == 3 -> "8.4"
            major == 8 && minor == 2 -> "8.2"
            major == 8 -> "8.0"
            major == 7 && minor >= 4 -> "7.5"
            major == 7 && minor == 3 -> "7.4"
            major == 7 && minor == 2 -> "7.3.3"
            major == 7 && minor == 1 -> "7.2"
            major == 7 -> "7.0.2"
            else -> "6.7.1"
        }
    }

    /** AGP 8+ needs JDK 17; AGP 7 runs on 11. */
    fun minimumJdkFor(agp: String?): Int {
        val major = agp?.substringBefore('.')?.toIntOrNull() ?: return 11
        return if (major >= 8) 17 else 11
    }
}
