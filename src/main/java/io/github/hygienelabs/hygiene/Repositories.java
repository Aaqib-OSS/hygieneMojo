package io.github.hygienelabs.hygiene;

import org.apache.maven.artifact.repository.ArtifactRepository;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.DistributionManagement;
import org.apache.maven.project.MavenProject;
import org.apache.maven.settings.Mirror;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// the servers that belong to the build: the repositories of the pom and of the settings, their mirrors and proxies
final class Repositories {

    private Repositories() {}

    // as host:port
    static Set<String> servers(MavenSession session) {
        MavenExecutionRequest request = session.getRequest();
        List<ArtifactRepository> repositories = new ArrayList<>(request.getRemoteRepositories());
        repositories.addAll(request.getPluginArtifactRepositories());
        List<String> addresses = new ArrayList<>(request.getMirrors().stream().map(Mirror::getUrl).toList());
        for (MavenProject project : session.getAllProjects()) {
            repositories.addAll(project.getRemoteArtifactRepositories());
            repositories.addAll(project.getPluginArtifactRepositories());
            DistributionManagement deploy = project.getDistributionManagement();
            if (deploy != null) {
                Stream.of(deploy.getRepository(), deploy.getSnapshotRepository()).filter(Objects::nonNull)
                        .forEach(repository -> addresses.add(repository.getUrl()));
            }
        }
        repositories.forEach(repository -> addresses.add(repository.getUrl()));

        Set<String> servers = addresses.stream().filter(Objects::nonNull).map(Repositories::server)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        request.getProxies().forEach(proxy -> servers.add(proxy.getHost().toLowerCase(Locale.ROOT) + ":" + proxy.getPort()));
        return servers;
    }

    // null when the address has no server, such as file:///...
    static String server(String address) {
        URI uri;
        try {
            uri = URI.create(address.strip());
        } catch (RuntimeException e) {
            return null;
        }
        if (uri.getHost() == null) return null;
        int port = uri.getPort() >= 0 ? uri.getPort() : "http".equalsIgnoreCase(uri.getScheme()) ? 80 : 443;
        return uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
    }
}
