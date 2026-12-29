package it;

import java.io.IOException;
import java.io.Writer;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;

/** Writes the class CityName for {@code @Named("x") class City}. */
@SupportedAnnotationTypes("it.Named")
public class NameProcessor extends AbstractProcessor {

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latest();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        for (Element element : round.getElementsAnnotatedWith(Named.class)) {
            String name = element.getSimpleName() + "Name";
            try (Writer code = processingEnv.getFiler().createSourceFile("it." + name, element).openWriter()) {
                code.write("package it; public class " + name + " { public String get() { return \""
                        + element.getAnnotation(Named.class).value() + "\"; } }");
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return true;
    }
}
