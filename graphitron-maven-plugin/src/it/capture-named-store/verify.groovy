// Verifies the named-store IT. invoker.properties already holds each run to succeeding or failing;
// this holds the failures to their reasons and the stores to where they belong.

def buildLog = new File(basedir, "build.log").text

def stores = { String home ->
    def found = []
    def directory = new File(basedir, home)
    if (directory.isDirectory()) {
        directory.eachFileRecurse { if (it.name == "store.mv.db") found << it }
    }
    found
}
def captured = { String graph, String home ->
    buildLog.contains("Captured graph '${graph}' into ${new File(basedir, home).canonicalPath}")
}

assert buildLog.contains("does not use graphitron-maven-plugin") :
    "A module without the plugin must be refused for that"
assert buildLog.contains("graphitron:capture@gen") :
    "An execution the run cannot see must be refused with its id"
assert buildLog.contains("already holds a graph named 'at-plugin-level'") &&
        buildLog.contains(new File(basedir, "same-name").canonicalPath) :
    "A name another project holds must be refused, naming both directories"

["in-execution", "at-plugin-level", "maven-config", "other-version"].each {
    assert captured(it, "named") : "Expected ${it} captured into the named store"
}
assert stores("named").size() == 1 : "One store holds them all: ${stores('named')}"

["in-execution", "at-plugin-level"].each {
    assert captured(it, "${it}/target/graphitron-model") :
        "Without a store named, ${it} is captured into its own build directory"
    assert stores("${it}/target/graphitron-model").size() == 1
}
assert !new File(basedir, "at-plugin-level/target/dev-store").exists() :
    "<storeDirectory> is the dev goal's and says nothing about capture"
assert !new File(basedir, "maven-config/target/from-config").exists() :
    "The store .mvn/maven.config names must not be written where the command line names another"
assert !new File(basedir, "same-name/target").exists() && !new File(basedir, "other-version/target").exists() :
    "A capture into a named store writes nothing in the project"
