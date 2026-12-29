package it;

import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;

/** The same under another name, so that the builds can tell the goals apart. */
@Mojo(name = "write", defaultPhase = LifecyclePhase.VALIDATE, threadSafe = true)
public class WriteMojo extends GenerateMojo {
}
