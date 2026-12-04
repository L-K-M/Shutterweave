plugins { kotlin("jvm") }
kotlin { jvmToolchain(21) }
dependencies { testImplementation(kotlin("test")) }
tasks.test { useJUnitPlatform() }

tasks.register<JavaExec>("runFixtures") {
    group = "verification"
    description = "Run deterministic generated imaging smoke fixtures"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("org.shutterweave.core.FixtureRunnerKt")
}
