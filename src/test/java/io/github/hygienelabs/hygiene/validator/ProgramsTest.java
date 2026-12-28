package io.github.hygienelabs.hygiene.validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;

import static io.github.hygienelabs.hygiene.TestProjects.write;
import static org.assertj.core.api.Assertions.assertThat;

class ProgramsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            git --version                                                       | git
            git                                                                 | git
            /usr/bin/git push https://user:hunter2hunter2@example.com           | git
            ./node/node index.js                                                | node
            C:\\Java\\bin\\JAVA.EXE -version                                    | java
            npm.cmd install                                                     | npm
            sh script.sh                                                        | sh
            bash -l                                                             | bash
            """)
    void takesTheNameWithoutTheRest(String command, String name) {
        assertThat(Programs.in(command)).containsExactly(name);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            /bin/sh -c cd '/home/me/my shop' && '/opt/jdk/bin/java' -jar a.jar           | java
            sh -c exec java -version                                                     | java
            bash -lc "npm" install && npx webpack                                        | npm,npx
            sh -ec TOKEN=hunter2hunter2 curl -d @file https://example.com                | curl
            sh -c cat a.txt && gzip a.txt > a.gz; echo done                                | cat,gzip
            sh -c java -jar a.jar 2>&1 &>log                                             | java
            sh -c $JAVA_HOME/bin/java -version                                           | java
            sh -c echo "a && b; c" && git status                                         | git
            sh -c ./my\\-tool --help                                                     | my-tool
            cmd.exe /X /C "cd /d C:\\shop && C:\\Java\\bin\\java.exe -jar a.jar"         | java
            cmd /c ""C:\\Java\\bin\\java.exe" -jar "a b.jar""                             | java
            cmd /c "C:\\Java\\bin\\java.exe" -jar "a b.jar"                               | java
            cmd /c npm.cmd it's & ECHO done                                              | npm
            cmd /c curl --user me:hunter2;hunter2 example.com                            | curl
            cmd /c curl example.com?a=1^&hunter2 & npm.cmd;install                       | curl,npm
            """)
    void looksIntoTheScriptOfAShell(String command, String names) {
        assertThat(Programs.in(command)).containsExactly(names.split(","));
    }

    // it is better to say sh than to leave something out
    @ParameterizedTest
    @ValueSource(strings = {
            "sh -c if true; then curl example.com; fi",
            "sh -c git log $(curl example.com)",
            "sh -c git log \"$(curl example.com)\"",
            "sh -c git log `curl example.com`",
            "sh -c diff <(curl example.com) a.txt",
            "sh -c $PROGRAM example.com",
            "sh -c eval $COMMAND",
            "sh -c (cd a && curl example.com)",
            "sh -c time -p curl example.com",
            "sh -c 'hunter2 ",
            "sh -c git push \"$1\" sh https://me:hunter2&hunter2@example.com",
            "sh -c git push ${2} sh origin https://me:hunter2;hunter2@example.com",
            "sh -c for_each \"$@\" sh hunter2;hunter2",
            "sh -c \"curl --user me:hunter2hunter2\"",
            "sh -c '/usr/bin/curl --user me:hunter2/hunter2'",
            "sh -c my\\ tool --help",
            "sh -c cd /tmp",
            "sh -c "})
    void namesTheShellWhenTheScriptIsNotClear(String command) {
        assertThat(Programs.in(command)).containsExactly("sh");
    }

    // the recording doesn't say where the path of the program ends
    @Test
    void findsAProgramWithSpacesInItsPath(@TempDir Path folder) throws IOException {
        Path program = write(folder, "Program Files/my java/java", "");

        assertThat(Programs.in(program + " -jar a.jar")).containsExactly("java");
        assertThat(Programs.in("sh -c cd /tmp && '" + program + "' -jar a.jar")).containsExactly("java");
        assertThat(Programs.in("cmd /c \"\"" + program + "\" -jar \"a b.jar\"\"")).containsExactly("java");
        assertThat(Programs.in(folder + "/gone here/java -jar")).containsExactly("gone");
    }
}
