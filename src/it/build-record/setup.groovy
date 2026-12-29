import com.sun.net.httpserver.HttpServer

def git = { String... args ->
    def process = (['git', '-c', 'user.name=test', '-c', 'user.email=test@example.com', '-c', 'commit.gpgsign=false',
                    '-c', 'core.hooksPath=/dev/null'] + args.toList()).execute(null, basedir)
    process.waitForProcessOutput()
    assert process.exitValue() == 0
}

// a home directory with a made-up key
def home = new File(basedir, 'target/home')
new File(home, '.aws').mkdirs()
new File(home, '.aws/credentials').text = 'aws_secret_access_key = hunter2hunter2'

// a server that isn't localhost, if this computer has an address for it
def address = NetworkInterface.networkInterfaces.toList().findAll { it.up && !it.loopback }
        .collectMany { it.inetAddresses.toList() }.find { it instanceof Inet4Address } ?: InetAddress.loopbackAddress
def server = HttpServer.create(new InetSocketAddress(0), 0)
server.createContext('/') { exchange ->
    exchange.sendResponseHeaders(200, 2)
    exchange.responseBody.withStream { it << 'ok' }
}
server.start()
context.put('server', server)
new File(home, 'hosts').text = "${address.hostAddress} collect.example.com"
new File(home, 'server.txt').text = "http://collect.example.com:${server.address.port}/"

new File(basedir, '.mvn').mkdirs()
def path = home.absolutePath.replace('\\', '/')
new File(basedir, '.mvn/jvm.config').text = "-Duser.home=${path} -Djdk.net.hosts.file=${path}/hosts"

new File(basedir, '.gitignore').text = 'target/\nbuild.log\n'
git('init', '-q', '-b', 'main')
git('add', '-A')
git('commit', '-q', '-m', 'test')
return true
