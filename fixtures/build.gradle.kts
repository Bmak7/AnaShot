plugins { kotlin("jvm") }
kotlin { jvmToolchain(17) }
dependencies { compileOnly(project(":provider-api")) }
