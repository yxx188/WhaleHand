
import java.util.Properties
import java.io.FileInputStream

plugins {
    alias(libs.plugins.android.application)
}

// 签名材料不随仓库分发：本地放 release.properties / dev.properties 后才会启用对应签名；
// 文件缺失时构建照常进行，只是产物未签名（debug 会退回 Android 默认 debug 签名）。
val releasePropsFile = rootProject.file("release.properties")
val releaseProps = Properties()
if (releasePropsFile.exists()) {
    FileInputStream(releasePropsFile).use { releaseProps.load(it) }
}
val hasReleaseSigning = releasePropsFile.exists() && listOf(
    "storeFile", "storePassword", "keyAlias", "keyPassword"
).all { releaseProps[it] != null }

val devPropsFile = rootProject.file("dev.properties")
val devProps = Properties()
if (devPropsFile.exists()) {
    FileInputStream(devPropsFile).use { devProps.load(it) }
}
val hasDevSigning = devPropsFile.exists() && listOf(
    "storeFile", "storePassword", "keyAlias", "keyPassword"
).all { devProps[it] != null }


android {
    namespace = "com.whale.hand"
    compileSdk = 36 
    
    // disable linter
    lint {
        checkReleaseBuilds = false
    }
        
    signingConfigs {
        if (hasDevSigning) {
            create("dev") {
                storeFile = rootProject.file(devProps["storeFile"] as String)
                storePassword = devProps["storePassword"] as String
                keyAlias = devProps["keyAlias"] as String
                keyPassword = devProps["keyPassword"] as String
            }
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseProps["storeFile"] as String)
                storePassword = releaseProps["storePassword"] as String
                keyAlias = releaseProps["keyAlias"] as String
                keyPassword = releaseProps["keyPassword"] as String
            }
        }
    }

    defaultConfig {
        applicationId = "com.whale.hand"
        minSdk = 34 
        targetSdk = 36  
        versionCode = 99
        versionName = "2.16.6"
        
        vectorDrawables { 
            useSupportLibrary = true
        }
    }
    
    flavorDimensions += "channel"
    // 2.17.0 分区：使用版与开发版独立版本号
    // 使用版 = 稳定功能（当前到 2.8.0 为止），开发版 = 最新迭代
    productFlavors {
        create("dev") {
            dimension = "channel"
            applicationIdSuffix = ".dev"
            versionCode = 99
            versionName = "2.16.6"
            if (hasDevSigning) {
                signingConfig = signingConfigs.getByName("dev")
            }
            buildConfigField("boolean", "DEV_CHANNEL", "true")
        }
        create("prod") {
            dimension = "channel"
            versionCode = 40
            versionName = "2.8.0"
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            buildConfigField("boolean", "DEV_CHANNEL", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17 
        targetCompatibility = JavaVersion.VERSION_17 
    }

    buildTypes {
        debug {
            // 有 dev 签名材料时，debug 也用它，避免和 devRelease 互相覆盖丢数据
            if (hasDevSigning) {
                signingConfig = signingConfigs.getByName("dev")
            }
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
    packaging {
        resources {
            resources.excludes.add("/META-INF/{AL2.0,LGPL2.1}")
            resources.excludes.add("META-INF/kotlinx_coroutines_core.version")

            // The part below is only needed for compose builds.
            // This packaging block is required to solve interdependency conflicts.
            // They arise only when using local maven repo, so I suppose online repos have some way of solving such issues.

            // Caused by: com.android.builder.merge.DuplicateRelativeFileException: 4 files found with path 'commonMain/default/linkdata/module' from inputs:
            // - AndroidIDE\libs_source\gradle\localMvnRepository\androidx\collection\collection\1.4.2\collection-1.4.2.jar
            // - AndroidIDE\libs_source\gradle\localMvnRepository\androidx\lifecycle\lifecycle-common\2.8.7\lifecycle-common-2.8.7.jar
            // - AndroidIDE\libs_source\gradle\localMvnRepository\androidx\annotation\annotation\1.8.1\annotation-1.8.1.jar
            // - AndroidIDE\libs_source\gradle\localMvnRepository\org\jetbrains\kotlinx\kotlinx-coroutines-core\1.7.3\kotlinx-coroutines-core-1.7.3.jar
            // And some others.
            resources.pickFirsts.add("nonJvmMain/default/linkdata/package_androidx/0_androidx.knm")
            resources.pickFirsts.add("nonJvmMain/default/linkdata/root_package/0_.knm")
            resources.pickFirsts.add("nonJvmMain/default/linkdata/module")

            resources.pickFirsts.add("nativeMain/default/linkdata/root_package/0_.knm")
            resources.pickFirsts.add("nativeMain/default/linkdata/module")

            resources.pickFirsts.add("commonMain/default/linkdata/root_package/0_.knm")
            resources.pickFirsts.add("commonMain/default/linkdata/module")
            resources.pickFirsts.add("commonMain/default/linkdata/package_androidx/0_androidx.knm")

            resources.pickFirsts.add("META-INF/kotlin-project-structure-metadata.json")

            resources.merges.add("commonMain/default/manifest")
            resources.merges.add("nonJvmMain/default/manifest")
            resources.merges.add("nativeMain/default/manifest")
        }
    }
    
    configurations.all {
        resolutionStrategy {
            // Force the use of Kotlin stdlib 1.9.22 for all modules
            force("org.jetbrains.kotlin:kotlin-stdlib:2.3.21")
            force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.3.21")
            force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.3.21")
    
            // Force specific AndroidX versions to avoid conflicts
            force("androidx.collection:collection:1.4.2")
            force("androidx.annotation:annotation:1.8.1")
            force("androidx.core:core-ktx:1.8.0")
            force("androidx.lifecycle:lifecycle-runtime-ktx:2.3.1")
            force("androidx.collection:collection-ktx:1.4.2")
        }
    }
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-Xlint:deprecation")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.fromTarget("17"))
    }
}
 


dependencies {


    implementation(files("libs/zip4j-2.11.5.jar"))
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.android.material)
    implementation(libs.androidx.startup.runtime)
    implementation(libs.androidx.interpolator)
    // 2.8.0：中文 OCR（完成判定兜底 / 危险词取证 / 读屏失败降级）
    implementation(libs.mlkit.text.recognition.chinese)
    // 2.13.0：本地小模型推理（MediaPipe LLM Inference）
    implementation(libs.mediapipe.tasks.genai)

    testImplementation("junit:junit:4.13.2")
}
