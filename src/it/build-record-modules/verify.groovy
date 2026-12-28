import groovy.json.JsonSlurper

def builds = new File(basedir, 'build.log').text.split('Scanning for projects').drop(1)
assert builds.size() == 3
def findings = { String build -> build.readLines().findAll { it.contains('HM-BLD-003 BuildRecorder') } }

// three goals at the same time. the thread of the second one writes after its goal has ended
def parallel = findings(builds[0])
assert parallel.size() == 3 : parallel
[
        'example-maven-plugin:generate starts git,',
        'example-maven-plugin:start writes late/late.txt,',
        'example-maven-plugin:write writes writer/Planted.java,'
].each { expected -> assert parallel.any { it.contains(expected) } : "${expected} is missing in ${parallel}" }
assert builds[0].contains('BUILD FAILURE')

// the rule is off, the record is still written
assert findings(builds[1]).isEmpty()
assert builds[1].contains('BUILD SUCCESS')

// a build that fails anyway keeps its reason, and says what was new until then
assert builds[2].contains('this goal always fails')
assert !builds[2].contains('a plugin did something new')
assert findings(builds[2]).any { it.contains('example-maven-plugin:write writes writer/Planted.java') }

def record = new JsonSlurper().parse(new File(basedir, 'target/hygiene-build-record.json'))
assert record['it.hygiene:example-maven-plugin'].programs == ['git']
assert !new File(basedir, 'program/target/hygiene-build-record.json').exists()
return true
