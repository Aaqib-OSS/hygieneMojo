def git = { String... args ->
    def process = (['git', '-c', 'user.name=test', '-c', 'user.email=test@example.com', '-c', 'commit.gpgsign=false',
                    '-c', 'core.hooksPath=/dev/null'] + args.toList()).execute(null as String[], basedir)
    process.consumeProcessOutput(System.out, System.err)
    assert process.waitFor() == 0
}
def change = { String path, Closure<String> edit ->
    def file = new File(basedir, path)
    file.setText(edit(file.getText('ISO-8859-1')), 'ISO-8859-1')
}

git('init', '-q', '-b', 'main')
git('add', '-A')
git('commit', '-q', '-m', 'feat: old version')
git('checkout', '-q', '-b', 'docs')

// another method and another order, both only visible when the annotation processor and the old library are used
change('library/src/main/java/it/City.java') {
    it.replace('A city.', 'A city in Europe, like K\u00f6ln.').replace('Zuerich', 'K\u00f6ln')
            .replace('int distance(int', 'long distance(long')
}
change('app/src/main/java/it/App.java') { it.replace('public class', '/** Starts here. */\npublic class') }
change('library/src/main/java/it/Texts.java') { it.replace('public class', '/** Helpers. */\npublic class') }
change('app/src/main/java/it/Clean.java') {
    def first = it.substring(it.indexOf('    Runnable first'), it.indexOf('    int second'))
    def second = it.substring(it.indexOf('    int second'), it.lastIndexOf('}'))
    'package it;\n\npublic class Clean {\n\n' + second + '\n' + first + '}\n'
}
change('app/pom.xml') { it.replace('</project>', '<!-- new -->\n</project>') }

git('add', '-A')
git('commit', '-q', '-m', 'docs: explain the city')
return true
