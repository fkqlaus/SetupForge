package setupforge.builder;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Consumer;

interface InstallerBuilder {
    Path compile(BuildProject project, ApplicationPackager.ApplicationImage image, Path work,
                 Path nsis, Consumer<String> log) throws IOException, InterruptedException;
}