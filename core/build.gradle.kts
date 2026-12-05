plugins { kotlin("jvm") }
kotlin { jvmToolchain(21) }
dependencies { testImplementation(kotlin("test")) }
tasks.test { useJUnitPlatform() }

tasks.register<JavaExec>("runFixtures") {
    group = "verification"
    description = "Run deterministic generated imaging smoke fixtures"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("ch.lkmc.shutterweave.core.FixtureRunnerKt")
}

tasks.register<JavaExec>("replaySample") {
    group = "verification"
    description = "Replay packed YUV sample: --args='sample.zip width height cropLeft cropTop FULL|LIMITED output.ppm'"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("ch.lkmc.shutterweave.core.SampleReplayKt")
}

tasks.register<JavaExec>("replayRawSample") {
    group = "verification"
    description = "Replay a packed RAW sample using explicit CFA and calibration assumptions"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("ch.lkmc.shutterweave.core.RawSampleReplayKt")
}
