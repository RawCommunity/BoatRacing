package es.jaie55.boatracing.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class YamlFileDocumentStore implements DocumentStore {
    private final Path dataFolder;

    YamlFileDocumentStore(java.io.File dataFolder) {
        this.dataFolder = dataFolder.toPath();
    }

    @Override
    public String read(String documentName) throws IOException {
        Path file = dataFolder.resolve(documentName);
        if (!Files.exists(file)) return null;
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    @Override
    public void write(String documentName, String content) throws IOException {
        Path file = dataFolder.resolve(documentName);
        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent != null ? parent : dataFolder, file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temp, content == null ? "" : content, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailure) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
