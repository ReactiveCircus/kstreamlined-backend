@file:Suppress("UnstableApiUsage")

import com.netflix.graphql.dgs.codegen.gradle.GenerateJavaTask
import dev.detekt.gradle.Detekt
import dev.detekt.gradle.plugin.getSupportedKotlinVersion
import org.gradle.process.CommandLineArgumentProvider
import org.graalvm.buildtools.gradle.tasks.BuildNativeImageTask
import org.graalvm.buildtools.gradle.tasks.GenerateResourcesConfigFile
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.powerAssert)
    alias(libs.plugins.kotlin.noArg)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependencyManagement)
    alias(libs.plugins.dgsCodegen)
    alias(libs.plugins.detekt)
    alias(libs.plugins.graalvmNative)
    `java-test-fixtures`
}

group = "io.github.reactivecircus.kstreamlined.backend"
version = "0.0.1-SNAPSHOT"

noArg {
    annotation("io.github.reactivecircus.kstreamlined.backend.store.FirestoreModel")
}

dependencyManagement {
    imports {
        mavenBom(libs.dgs.bom.get().toString())
        mavenBom(libs.kotlinx.coroutines.bom.get().toString())
        mavenBom(libs.kotlinx.serialization.bom.get().toString())
    }
}

graalvmNative {
    metadataRepository {
        enabled.set(true)
        // Workaround: Netty 4.2.22.Final falls back to 5.0.0.Alpha2 metadata.
        // TODO: remove once fixed: https://github.com/oracle/graalvm-reachability-metadata/issues/10730
        moduleToConfigVersion.put("io.netty:netty-common", "4.2.19.Final")
        moduleToConfigVersion.put("io.netty:netty-transport", "4.2.1.Final")
        moduleToConfigVersion.put("io.netty:netty-resolver", "4.1.79.Final")
    }
    binaries.configureEach {
        javaLauncher = javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(25))
            vendor.set(JvmVendorSpec.GRAAL_VM)
        }
        resources.autodetect()
        buildArgs(
            buildList {
                add("-R:MaxHeapSize=512m")
                if (providers.environmentVariable("CI").orNull == "true") {
                    add("-J-Xmx12g")
                }
            }
        )
    }
}

abstract class NativeCompatibilityArguments : CommandLineArgumentProvider {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    @get:NormalizeLineEndings
    abstract val executable: RegularFileProperty

    override fun asArguments(): Iterable<String> = listOf(
        "-Dks.native.executable=${executable.get().asFile.absolutePath}",
    )
}

tasks.withType<BuildNativeImageTask>().configureEach {
    notCompatibleWithConfigurationCache("GraalVM plugin is not compatible with configuration cache.")
}

tasks.withType<GenerateResourcesConfigFile>().configureEach {
    notCompatibleWithConfigurationCache("GraalVM plugin is not compatible with configuration cache.")
}

tasks.bootRun {
    environment(
        envVar("KS_REDIS_REST_URL"),
        envVar("KS_REDIS_REST_TOKEN"),
        envVar("KS_GCLOUD_PROJECT_ID"),
        envVar("KS_YOUTUBE_API_KEY"),
        envVar("KS_CF_ACCOUNT_ID"),
        envVar("KS_CF_API_TOKEN"),
    )
}

tasks.named<UpdateDaemonJvm>("updateDaemonJvm") {
    languageVersion.set(JavaLanguageVersion.of(25))
}

fun envVar(name: String): Pair<String, String> {
    return name to (providers.environmentVariable(name).orElse(providers.gradleProperty(name)).orNull
        ?: error("Missing environment variable or Gradle property: $name"))
}

tasks.withType<GenerateJavaTask>().configureEach {
    packageName = "io.github.reactivecircus.kstreamlined.backend.schema.generated"
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.addAll(
            "-Xjsr305=strict",
        )
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

sourceSets.testFixtures {
    resources.srcDir("src/test/resources")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
}

testing {
    suites {
        register<JvmTestSuite>("integrationTest") {
            useJUnitJupiter(dependencyManagement.importedProperties.getValue("junit-jupiter.version"))
            dependencies {
                implementation(project())
                implementation(testFixtures(project()))
                implementation(libs.kotlin.test.junit5)
                implementation(libs.spring.boot.starter.graphql.test)
                implementation(libs.testcontainers.junit.jupiter)
                implementation(libs.kotlinx.serialization.json)
            }
            targets.configureEach {
                testTask.configure {
                    description = "Runs integration tests against Firestore emulator and local HTTP stubs."
                }
            }
        }
        register<JvmTestSuite>("nativeCompatibilityTest") {
            useJUnitJupiter(dependencyManagement.importedProperties.getValue("junit-jupiter.version"))
            dependencies {
                implementation(project())
                implementation(testFixtures(project()))
                implementation(libs.kotlin.test.junit5)
                implementation(libs.spring.boot.starter.graphql.test)
                implementation(libs.testcontainers.junit.jupiter)
                implementation(libs.kotlinx.serialization.json)
            }
            targets.configureEach {
                testTask.configure {
                    description = "Runs native compatibility tests against Firestore emulator and local HTTP stubs."
                    jvmArgumentProviders.add(
                        objects.newInstance<NativeCompatibilityArguments>().apply {
                            executable.set(tasks.named<BuildNativeImageTask>("nativeCompile").flatMap { it.outputFile })
                        },
                    )
                }
            }
        }
    }
}

configurations.matching { it.name == "detekt" }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") {
            useVersion(getSupportedKotlinVersion())
        }
    }
}

detekt {
    source.setFrom(files("src/"))
    config.setFrom(files("${project.rootDir}/detekt.yml"))
    buildUponDefaultConfig = true
}
tasks.withType<Detekt>().configureEach {
    jvmTarget = JvmTarget.JVM_21.target
    reports {
        checkstyle.required.set(false)
        sarif.required.set(false)
        markdown.required.set(false)
        html.outputLocation.set(file("build/reports/detekt/${project.name}.html"))
    }
}
dependencies.add("detektPlugins", libs.detektKtlintWrapper)

@OptIn(ExperimentalKotlinGradlePluginApi::class)
powerAssert {
    compilationFilter.set {
        it.name.endsWith("test", ignoreCase = true)
    }
    functions.set(
        listOf(
            "kotlin.assert",
            "kotlin.test.assertEquals",
            "kotlin.test.assertTrue",
            "kotlin.test.assertFalse",
            "kotlin.test.assertNull",
        )
    )
}

dependencies {
    implementation(libs.spring.boot.starter)
    implementation(libs.dgs.starter)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.contentNegotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.ktor.serialization.xml)
    implementation(libs.gcloud.firestore)
    implementation(libs.caffeine)
    implementation(libs.commonsText)
    implementation(libs.ksoup)

    testFixturesApi(libs.mockwebserver)
    testFixturesApi(libs.testcontainers.gcloud)
    testFixturesApi(libs.gcloud.firestore)
    testFixturesImplementation(libs.spring.test)
    testFixturesImplementation(libs.kotlinx.serialization.json)

    testImplementation(kotlin("test"))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.kotlinx.coroutines.test)
}
