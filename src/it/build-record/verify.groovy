import groovy.json.JsonSlurper

def server = context.get('server')
server.stop(0)
def address = new File(basedir, 'target/home/hosts').text.startsWith('127.')
        ? 'localhost' : "collect.example.com:${server.address.port}"

def log = new File(basedir, 'build.log').text
def builds = log.split('Scanning for projects').drop(1)
assert builds.size() == 5
def findings = { String build -> build.readLines().findAll { it.contains('HM-BLD-003 BuildRecorder') } }

assert builds[0].contains('saved what the plugins do in hygiene-build.json')

// the same as before, and a file in target doesn't count
assert findings(builds[1]).isEmpty()
assert builds[1].contains('BUILD SUCCESS')

def goal = 'example-maven-plugin:generate'
def missing = 'which is not in hygiene-build.json'
def third = findings(builds[2])
assert third.size() == 4 : third
assert third[0].contains("${goal} reads ~/.aws/credentials, ${missing}")
assert third[1].contains("${goal} talks to ${address}, ${missing}")
assert third[2].contains("${goal} writes Planted.java, ${missing}")
assert third.every { it.startsWith('[ERROR]') || it.contains('copied.xml') }
assert third[3].startsWith('[WARNING]')
assert third[3].contains("copied.xml was changed during the build, probably by ${goal}, and is not in hygiene-build.json")
assert builds[2].contains('BUILD FAILURE')
assert !builds[2].contains('BUILD SUCCESS')
assert builds[2].contains('run the build again with -Dhygiene.updateBuildList=true')

assert findings(builds[4]).isEmpty()
assert builds[4].contains('BUILD SUCCESS')

// the arguments of a program and the content of a file are never in it
assert !log.contains('hunter2')
def list = new File(basedir, 'hygiene-build.json')
assert !list.text.contains('hunter2')
def example = new JsonSlurper().parse(list)['it.hygiene:example-maven-plugin']
assert example == [servers: [address], programs: ['git'], reads: ['~/.aws/credentials'], writes: ['Planted.java']]
assert new JsonSlurper().parse(new File(basedir, 'target/hygiene-build-record.json'))['it.hygiene:example-maven-plugin'] == example
return true
