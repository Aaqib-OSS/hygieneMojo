import groovy.json.JsonSlurper

def log = new File(basedir, 'build.log').text
def output = log.readLines().findAll { it =~ /^\[(INFO|WARNING)] (HygieneMojo|The |  it\.|Not |Can't|\[HM)/ }*.replaceFirst(/^\[\w+] /, '')
def report = 'HygieneMojo: report written to ' + new File(basedir, 'target/hygiene-compare.json')

def expected = [
        'HygieneMojo: compared 4 Java files with main, 5 classes',
        'The compiled code is the same, except for:',
        '  it.City: distance',
        // from the annotation processor
        '  it.CityName: get',
        // only has a new comment, but calls another method of the library
        '  it.App: main',
        '  it.Clean (only the order of its fields and methods)',
        'Not compared, because only the Java files of the program are: app/pom.xml',
        report,
        '[HM-SCM-002 CompareMojo] Every commit since main is docs or style, but the compiled code of it.City changed',
        '[HM-SCM-002 CompareMojo] Every commit since main is docs or style, but the compiled code of it.CityName changed',
        '[HM-SCM-002 CompareMojo] Every commit since main is docs or style, but the compiled code of it.App changed',
]
// with the folders target/classes, and with the jars of the modules
assert output == expected + expected
assert log.contains('commits that are only docs or style changed the compiled code (failOnWarning=true)')

def json = new JsonSlurper().parse(new File(basedir, 'target/hygiene-compare.json'), 'UTF-8')
assert !json.same
assert json.classes == 5
assert json.changed*.kind == ['changed', 'changed', 'changed', 'order']
assert json.unknown == []
assert json.notCompared == ['app/pom.xml']

// both versions stay there to look at
assert new File(basedir, 'target/hygiene-compare/old/it.hygiene.library/classes/it/City.class').isFile()
assert new File(basedir, 'target/hygiene-compare/new/it.hygiene.library/classes/it/City.class').isFile()
return true
