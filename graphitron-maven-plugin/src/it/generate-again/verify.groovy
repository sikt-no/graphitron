// A module built three times with nothing changed. generate reads the module's own classes, which
// Maven compiles after it, so the second build has met something new and generates; the third has
// not, and compiles what is there.
def log = new File(basedir, "build.log").text
def builds = log.split("Scanning for projects", -1).drop(1)
assert builds.length == 3 : "Expected three builds in the log but found ${builds.length}"

def upToDate = "Nothing has changed since the last run: the generated code is up to date"
assert !builds[0].contains(upToDate) && !builds[0].contains("Generating again") :
    "The first build has no last run to compare with"
assert builds[1].contains("Generating again: the classpath entry") && builds[1].contains("classes changed") :
    "The second build meets the module's classes, compiled since"
assert builds[2].contains(upToDate) : "The third build has nothing new to read"

// The catalog's own warnings among them, which reach the log beside the others.
def warnings = builds.collect { build -> build.readLines().findAll { it.contains("warning: ") } }
assert warnings[0].any { it.contains("KjerneJooqGenerator metadata on table 'node_metadata_half' is malformed") }
assert warnings[0].any { it.contains("KjerneJooqGenerator legacy key metadata on table") }
assert warnings[0].any { it.contains("schema.graphqls:") }
assert warnings[2] == warnings[0] : "A build that generates nothing shows the last run's warnings"
builds.each { assert it.contains("BUILD SUCCESS") }

assert new File(basedir, "target/classes/no/sikt/it/generated/Graphitron.class").exists() :
    "The generated code is compiled"
assert !new File(basedir, "target/graphitron-model").exists() : "generate leaves no fact store"
