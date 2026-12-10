plugins {
    kotlin("jvm") version "2.2.10"
    application
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime:1.23.2")
}

kotlin {
    jvmToolchain(21)
    sourceSets.main {
        kotlin.srcDir("../app/src/main/java")
        kotlin.include("cn/shiyi/memory/core/**/*.kt", "cn/shiyi/memory/harness/**/*.kt")
    }
}

application {
    mainClass.set("cn.shiyi.memory.harness.MainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = projectDir
}

tasks.register<JavaExec>("verifyDecode") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("cn.shiyi.memory.harness.DecodeVerificationKt")
    maxHeapSize = "256m"
}

tasks.register<JavaExec>("runThresholdProbe") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("cn.shiyi.memory.harness.ThresholdProbeKt")
    workingDir = projectDir
}
