import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Part of the public API: clients, JSON values and flows appear in signatures.
    api(libs.okhttp)
    api(libs.serialization.json)
    api(libs.coroutines.core)
    implementation(libs.commonmark)
    implementation(libs.commonmark.strikethrough)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
}

tasks.test {
    // The MDX samples are shared with the desktop and iOS tests, so they are read in place.
    val mdxFixtures = rootDir.resolve("../tests/fixtures/mdx").canonicalFile
    inputs.dir(mdxFixtures)
    systemProperty("stem.mdxFixtures", mdxFixtures.path)
}
