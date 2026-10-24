import java.net.URI
import java.security.MessageDigest

plugins { alias(libs.plugins.android.library) }

abstract class PreparePdfNative @javax.inject.Inject constructor(
    private val archives: org.gradle.api.file.ArchiveOperations,
    private val files: org.gradle.api.file.FileSystemOperations,
) : DefaultTask() {
    @get:InputFile abstract val distribution: RegularFileProperty
    @get:InputDirectory abstract val headers: DirectoryProperty
    @get:InputFile abstract val headerChecksums: RegularFileProperty
    @get:Input abstract val qpdfVersion: Property<String>
    @get:Input abstract val jpegVersion: Property<String>
    @get:OutputDirectory abstract val destination: DirectoryProperty
    @get:LocalState abstract val downloads: DirectoryProperty

    private fun verified(file: File, hash: String) {
        val actual = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
        check(actual == hash) { "PDF dependency checksum mismatch: ${file.name}" }
    }

    @TaskAction fun prepare() {
        val root = destination.get().asFile
        val checksums = groovy.json.JsonSlurper().parse(headerChecksums.get().asFile) as Map<*, *>
        check(headers.get().asFile.listFiles().orEmpty().filter { it.extension == "h" }.map { it.name }.toSet() == checksums.keys)
        checksums.forEach { (name, hash) -> verified(headers.file(name.toString()).get().asFile, hash.toString()) }
        val aar = distribution.get().asFile
        verified(aar, "f80b8d2166f226e0ed0a50b7014cea91e297952c5e0ac158f10ff62c74d7e318")
        files.copy { from(archives.zipTree(aar)); include("jni/**/libpdfium.so"); into(root.resolve("pdfium")) }
        fun source(name: String, url: String, hash: String) {
            val archive = downloads.file("$name.tar.gz").get().asFile
            if (!archive.exists()) {
                archive.parentFile.mkdirs()
                val pending = File(archive.path + ".pending")
                try {
                    URI(url).toURL().openConnection().apply {
                        connectTimeout = 30000; readTimeout = 30000
                    }.getInputStream().use { input -> pending.outputStream().use { input.copyTo(it) } }
                    verified(pending, hash)
                    check(pending.renameTo(archive))
                } finally { pending.delete() }
            }
            verified(archive, hash)
            files.copy {
                from(archives.tarTree(archive))
                eachFile { path = path.substringAfter('/') }
                includeEmptyDirs = false
                into(root.resolve(name))
            }
        }
        source("qpdf", "https://github.com/qpdf/qpdf/releases/download/v${qpdfVersion.get()}/qpdf-${qpdfVersion.get()}.tar.gz",
            "8a58af5b6141319287c1883bec8bd1bd545b7567b7fc5e6ce5d25a1c85f36397")
        source("jpeg", "https://github.com/libjpeg-turbo/libjpeg-turbo/releases/download/${jpegVersion.get()}/libjpeg-turbo-${jpegVersion.get()}.tar.gz",
            "6f30092cef9fb839779646608f4ee14ae3cbac989c47fa05e841b0841f09878e")
    }
}
val pdfiumDistribution = configurations.create("pdfiumDistribution") { isTransitive = false }
val nativeDeps = layout.buildDirectory.dir("nativeDeps")
val preparePdfNative = tasks.register<PreparePdfNative>("preparePdfNative") {
    distribution.set(layout.file(providers.provider { pdfiumDistribution.singleFile }))
    headers.set(layout.projectDirectory.dir("third_party/pdfium/include"))
    headerChecksums.set(layout.projectDirectory.file("third_party/pdfium/header-checksums.json"))
    qpdfVersion.set(libs.versions.qpdf)
    jpegVersion.set(libs.versions.libjpegTurbo)
    destination.set(nativeDeps)
    downloads.set(layout.buildDirectory.dir("downloads"))
}

android {
    namespace = "com.andyvale.notetaking.engine.pdf"
    compileSdk = 37
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        minSdk = 33
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") }
        externalNativeBuild.cmake.arguments += "-DPDF_DEPS=${nativeDeps.get().asFile.absolutePath}"
    }
    buildFeatures { aidl = true }
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = libs.versions.cmake.get()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
androidComponents.onVariants { variant ->
    variant.sources.assets?.addStaticSourceDirectory(file("third_party/licenses").absolutePath)
    variant.androidTest?.sources?.assets?.addStaticSourceDirectory(rootProject.file("testing/pdf/fixtures").absolutePath)
}
kotlin { jvmToolchain(17) }
tasks.configureEach {
    if (name.startsWith("configureCMake") || name.startsWith("buildCMake") ||
        name.contains("merge", true) && name.endsWith("JniLibFolders")) dependsOn(preparePdfNative)
}
dependencies {
    add(pdfiumDistribution.name, libs.pdfium.core)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.activity)
    androidTestImplementation(project(":engine:ink"))
}
