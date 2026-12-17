package es.jaie55.boatracing.util;

import es.jaie55.boatracing.BoatRacingPlugin;

import org.bukkit.configuration.ConfigurationSection;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class DocumentStoreFactory {
    private static boolean jdbcLoaded;
    private static final AtomicBoolean JDBC_DOWNLOAD_RUNNING = new AtomicBoolean(false);

    private record DriverJar(String fileName, String mavenUrl, String checksumBase64) {
    }

    private static final DriverJar SQLITE_JDBC = new DriverJar(
            "sqlite-jdbc-3.46.1.0.jar",
            "https://repo1.maven.org/maven2/org/xerial/sqlite-jdbc/3.46.1.0/sqlite-jdbc-3.46.1.0.jar",
            "bcdGTjgDZI0/8YpzWbq2rfB5/NhJWxiZH29e3Lisbjs=");
    private static final DriverJar SLF4J_API = new DriverJar(
            "slf4j-api-2.0.16.jar",
            "https://repo1.maven.org/maven2/org/slf4j/slf4j-api/2.0.16/slf4j-api-2.0.16.jar",
            "oSV43eG6AL2bgW04iguHmSjQC6s8g8JA9wE79BlsV5o=");
    private static final DriverJar SLF4J_SIMPLE = new DriverJar(
            "slf4j-simple-2.0.16.jar",
            "https://repo1.maven.org/maven2/org/slf4j/slf4j-simple/2.0.16/slf4j-simple-2.0.16.jar",
            "7/wyAYZYvqCdHgjH0QYMytRsCGlg9YPQfdf/6cEXKkc=");
    private static final DriverJar MYSQL_JDBC = new DriverJar(
            "mysql-connector-j-8.4.0.jar",
            "https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.4.0/mysql-connector-j-8.4.0.jar",
            "13lih30BB3fP+ZcBXakO5onw9Lt2hINA4UiPK4MzKvU=");

    private DocumentStoreFactory() {
    }

    public static DocumentStore create(BoatRacingPlugin plugin) {
        ConfigurationSection database = plugin.getConfig().getConfigurationSection("database");
        String mode = resolveMode(database);
        if ("YAML".equalsIgnoreCase(mode)) {
            return new YamlFileDocumentStore(plugin.getDataFolder());
        }

        File libDir = new File(plugin.getDataFolder(), "lib");
        if (!libDir.exists() && !libDir.mkdirs() && !libDir.isDirectory()) {
            plugin.getLogger().warning("Could not create JDBC driver directory " + libDir.getAbsolutePath()
                    + "; using local YAML storage.");
            return new YamlFileDocumentStore(plugin.getDataFolder());
        }
        List<DriverJar> required = requiredJars(mode);
        List<DriverJar> missing = findMissingJars(libDir, required);
        if (!missing.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (DriverJar jar : missing) names.add(jar.fileName());
            plugin.getLogger().warning("JDBC driver files are missing or invalid in " + libDir.getAbsolutePath()
                    + " (" + String.join(", ", names) + "). Downloading them asynchronously; using local YAML "
                    + "storage for this startup. Restart the server after the download completes to enable "
                    + mode + " storage (or place the JARs manually in that folder).");
            scheduleAsyncDownload(plugin, libDir, missing);
            return new YamlFileDocumentStore(plugin.getDataFolder());
        }

        if (!jdbcLoaded) {
            loadJdbcDrivers(plugin, libDir);
        }

        boolean migrateLegacyYaml = database == null || database.getBoolean("migrate-legacy-yaml", true);
        String tableName = database != null ? database.getString("table", "boatracing_data") : "boatracing_data";

        try {
            if ("MYSQL".equalsIgnoreCase(mode)) {
                String host = database != null ? database.getString("mysql.host", "localhost") : "localhost";
                int port = database != null ? database.getInt("mysql.port", 3306) : 3306;
                String databaseName = database != null ? database.getString("mysql.database", "boatracing") : "boatracing";
                String username = database != null ? database.getString("mysql.username", "root") : "root";
                String password = database != null ? database.getString("mysql.password", "") : "";
                String parameters = database != null ? database.getString("mysql.parameters", "") : "";
                if (parameters == null || parameters.isBlank()) {
                    parameters = "useUnicode=true&characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
                }
                String jdbcUrl = "jdbc:mysql://" + host + ":" + port + "/" + databaseName + "?" + parameters;
                return new JdbcDocumentStore(plugin.getLogger(), jdbcUrl, username, password, tableName,
                        plugin.getDataFolder(), migrateLegacyYaml, JdbcDocumentStore.Dialect.MYSQL);
            }

            File sqliteFile = new File(plugin.getDataFolder(), database != null ? database.getString("sqlite.file", "boatracing.db") : "boatracing.db");
            String jdbcUrl = "jdbc:sqlite:" + sqliteFile.getAbsolutePath().replace('\\', '/');
            return new JdbcDocumentStore(plugin.getLogger(), jdbcUrl, "", "", tableName,
                    plugin.getDataFolder(), migrateLegacyYaml, JdbcDocumentStore.Dialect.SQLITE);
        } catch (SQLException e) {
            plugin.getLogger().warning("Database storage unavailable, falling back to local YAML files: " + e.getMessage());
            return new YamlFileDocumentStore(plugin.getDataFolder());
        }
    }

    private static List<DriverJar> requiredJars(String mode) {
        if ("MYSQL".equalsIgnoreCase(mode)) {
            return List.of(MYSQL_JDBC, SLF4J_API, SLF4J_SIMPLE);
        }
        return List.of(SQLITE_JDBC, SLF4J_API, SLF4J_SIMPLE);
    }

    private static List<DriverJar> findMissingJars(File libDir, List<DriverJar> required) {
        List<DriverJar> missing = new ArrayList<>();
        for (DriverJar jar : required) {
            File file = new File(libDir, jar.fileName());
            if (!file.isFile() || !checksumMatches(file, jar.checksumBase64())) {
                missing.add(jar);
            }
        }
        return missing;
    }

    private static synchronized void loadJdbcDrivers(BoatRacingPlugin plugin, File libDir) {
        if (jdbcLoaded) return;
        jdbcLoaded = true;

        File[] jars = libDir.listFiles((dir, name) -> name.endsWith(".jar"));
        if (jars == null || jars.length == 0) {
            plugin.getLogger().warning("No JDBC drivers found in " + libDir.getAbsolutePath()
                    + "; database modes SQLITE/MYSQL will not be available. Set database.mode to YAML or place the driver JARs in the lib folder.");
            return;
        }

        try {
            URL[] urls = new URL[jars.length];
            for (int i = 0; i < jars.length; i++) {
                urls[i] = jars[i].toURI().toURL();
            }
            URLClassLoader loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader());

            for (File jar : jars) {
                String name = jar.getName().toLowerCase();
                String driverClass = name.contains("sqlite") ? "org.sqlite.JDBC" :
                        name.contains("mysql") ? "com.mysql.cj.jdbc.Driver" : null;
                if (driverClass == null) continue;

                try {
                    Class<?> dc = loader.loadClass(driverClass);
                    Driver driver = (Driver) dc.getDeclaredConstructor().newInstance();
                    DriverManager.registerDriver(new DriverDelegate(driver));
                    plugin.getLogger().info("Loaded JDBC driver: " + driverClass);
                } catch (Exception e) {
                    plugin.getLogger().warning("Failed to load JDBC driver " + driverClass + ": " + e.getMessage());
                }
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to set up JDBC classpath: " + e.getMessage());
        }
    }

    private static void scheduleAsyncDownload(BoatRacingPlugin plugin, File libDir, List<DriverJar> missing) {
        if (!JDBC_DOWNLOAD_RUNNING.compareAndSet(false, true)) return;
        List<DriverJar> snapshot = List.copyOf(missing);
        try {
            SchedulerCompat.runAsyncNow(plugin, () -> {
                try {
                    if (!libDir.exists()) libDir.mkdirs();
                    List<String> failed = new ArrayList<>();
                    for (DriverJar jar : snapshot) {
                        if (!downloadAndVerify(plugin, libDir, jar)) failed.add(jar.fileName());
                    }
                    if (failed.isEmpty()) {
                        plugin.getLogger().info("JDBC drivers downloaded and verified. Restart the server to enable database storage.");
                    } else {
                        plugin.getLogger().warning("Some JDBC drivers could not be downloaded (" + String.join(", ", failed)
                                + "). Database storage remains unavailable; place the JARs in " + libDir.getAbsolutePath()
                                + " and restart when convenient.");
                    }
                } catch (Throwable throwable) {
                    plugin.getLogger().warning("Asynchronous JDBC driver download failed: " + throwable.getMessage());
                } finally {
                    JDBC_DOWNLOAD_RUNNING.set(false);
                }
            });
        } catch (Throwable throwable) {
            JDBC_DOWNLOAD_RUNNING.set(false);
            plugin.getLogger().warning("Could not schedule asynchronous JDBC driver download: " + throwable.getMessage()
                    + ". Place the driver JARs manually in " + libDir.getAbsolutePath() + " and restart.");
        }
    }

    private static boolean downloadAndVerify(BoatRacingPlugin plugin, File libDir, DriverJar jar) {
        File target = new File(libDir, jar.fileName());
        Path temp = null;
        try {
            plugin.getLogger().info("Downloading JDBC driver asynchronously: " + jar.fileName() + " ...");
            URL url = new URL(jar.mavenUrl());
            URLConnection connection = url.openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(15000);
            temp = Files.createTempFile(libDir.toPath(), jar.fileName() + "-", ".tmp");
            try (InputStream in = connection.getInputStream()) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!checksumMatches(temp.toFile(), jar.checksumBase64())) {
                plugin.getLogger().warning("JDBC driver " + jar.fileName() + " checksum mismatch after download; discarding.");
                return false;
            }
            Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            temp = null;
            plugin.getLogger().info("Downloaded and verified JDBC driver: " + jar.fileName());
            return true;
        } catch (IOException exception) {
            plugin.getLogger().warning("Failed to download JDBC driver " + jar.fileName() + ": " + exception.getMessage());
            return false;
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (IOException ignored) { }
            }
        }
    }

    private static boolean checksumMatches(File file, String expectedBase64) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(Files.readAllBytes(file.toPath()));
            return java.util.Base64.getEncoder().encodeToString(hash).equals(expectedBase64);
        } catch (NoSuchAlgorithmException | IOException e) {
            return false;
        }
    }

    private static class DriverDelegate implements Driver {
        private final Driver delegate;

        DriverDelegate(Driver delegate) {
            this.delegate = delegate;
        }

        @Override
        public java.sql.Connection connect(String url, java.util.Properties info) throws SQLException {
            return delegate.connect(url, info);
        }

        @Override
        public boolean acceptsURL(String url) throws SQLException {
            return delegate.acceptsURL(url);
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, java.util.Properties info) throws SQLException {
            return delegate.getPropertyInfo(url, info);
        }

        @Override
        public int getMajorVersion() {
            return delegate.getMajorVersion();
        }

        @Override
        public int getMinorVersion() {
            return delegate.getMinorVersion();
        }

        @Override
        public boolean jdbcCompliant() {
            return delegate.jdbcCompliant();
        }

        @Override
        public java.util.logging.Logger getParentLogger() throws java.sql.SQLFeatureNotSupportedException {
            return delegate.getParentLogger();
        }
    }

    private static String resolveMode(ConfigurationSection database) {
        if (database == null) return "SQLITE";

        String mode = database.getString("mode", "");
        if (mode != null && !mode.isBlank()) {
            return mode.trim().toUpperCase(java.util.Locale.ROOT);
        }

        boolean enabled = database.getBoolean("enabled", true);
        if (!enabled) return "YAML";
        String legacyType = database.getString("type", "SQLITE");
        return legacyType == null || legacyType.isBlank()
                ? "SQLITE"
                : legacyType.trim().toUpperCase(java.util.Locale.ROOT);
    }
}
