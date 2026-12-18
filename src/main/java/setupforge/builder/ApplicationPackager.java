package setupforge.builder;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Consumer;

interface ApplicationPackager {
    record ApplicationImage(Path directory, String launcher, String arguments) {}

    ApplicationImage createImage(BuildProject project, Path work, Path builderJar,
                                 Consumer<String> log) throws IOException, InterruptedException;
}