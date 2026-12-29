import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Comprobantes de Yape, Plin y bancos: lectura por plantilla, memoria de huellas, campos y búsqueda. Kotlin puro (KMP).
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

