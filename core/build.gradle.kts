// Regras e consultas sem Android: usadas pelo app e pelo coletor que roda no GitHub Actions.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

application {
    mainClass.set("com.gilgandi.appfilmes.coletor.MainKt")
}

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    testImplementation("junit:junit:4.13.2")
}

// Jogos de Xbox: ./gradlew :core:jogos --args="/caminho/da/pasta"
tasks.register<JavaExec>("jogos") {
    group = "application"
    mainClass.set("com.gilgandi.appfilmes.coletor.Jogos")
    classpath = sourceSets["main"].runtimeClasspath
}
