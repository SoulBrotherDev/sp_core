package pt.soulproject.survival.core;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.text.NumberFormat;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class SPCore extends JavaPlugin {
    public static final String FRAMEWORK_NAME = "SP Survival Framework";
    public static final String FRAMEWORK_VERSION = "1.2.0";
    public static final int STORAGE_SCHEMA_VERSION = 1;

    public enum StorageMode { LOCAL, MARIADB }

    private static SPCore instance;
    private final Map<UUID, Double> balances = new ConcurrentHashMap<>();
    private final Map<String, String> modules = new ConcurrentHashMap<>();
    private Properties settings;
    private Properties databaseSettings;
    private Path databaseSettingsFile;
    private Path localStorageDir;
    private Path legacyBalancesFile;
    private double startingBalance;

    private StorageMode storageMode = StorageMode.LOCAL;
    private String storageStatus = "LOCAL";
    private boolean mirrorLocal = true;
    private boolean fallbackLocal = true;
    private boolean preferLocalShadowOnce = false;
    private Driver mariaDriver;
    private URLClassLoader mariaLoader;
    private String mariaUrl;
    private Properties mariaProps;
    private long lastDatabaseOk;

    @Override
    public void onEnable() {
        instance = this;
        try {
            Files.createDirectories(getDataFolder().toPath());
            loadSettings();
            initStorage();
            loadBalances();
            registerModule("sp_core", FRAMEWORK_VERSION);
            if(preferLocalShadowOnce && storageMode==StorageMode.MARIADB) Bukkit.getScheduler().runTaskLater(this,this::clearPreferLocalShadowFlag,200L);
            getLogger().info(FRAMEWORK_NAME + " " + FRAMEWORK_VERSION + " ativo. Storage=" + storageStatus);
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Falha ao iniciar sp_core", e);
            throw new RuntimeException(e);
        }
    }

    @Override public void onDisable() {
        saveBalances();
        try { if (mariaLoader != null) mariaLoader.close(); } catch (IOException ignored) {}
        mariaLoader = null; mariaDriver = null; instance = null;
    }

    public static SPCore getInstance() {
        if (instance == null) throw new IllegalStateException("sp_core ainda nao esta ativo");
        return instance;
    }

    public void registerModule(String module, String version) {
        if (module == null || module.isBlank()) return;
        modules.put(module.toLowerCase(Locale.ROOT), version == null ? "?" : version);
    }
    public void unregisterModule(String module) { if (module != null) modules.remove(module.toLowerCase(Locale.ROOT)); }
    public Map<String,String> modules() { return Collections.unmodifiableMap(new TreeMap<>(modules)); }
    public boolean moduleLoaded(String module) { return module != null && modules.containsKey(module.toLowerCase(Locale.ROOT)); }

    private void loadSettings() throws IOException {
        Path file = getDataFolder().toPath().resolve("sp_core.properties");
        settings = new Properties();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { settings.load(r); }
        } else {
            settings.setProperty("starting-balance", "500.0");
            settings.setProperty("currency-symbol", "€");
            settings.setProperty("prefix", "&8[&6SP&8] &7");
            settings.setProperty("server-name", "Soul Survival");
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) { settings.store(w, "Soul Survival - sp_core"); }
        }
        startingBalance = parseDouble(settings.getProperty("starting-balance"), 500.0);
    }

    private void initStorage() throws Exception {
        localStorageDir = getDataFolder().toPath().resolve("storage");
        Files.createDirectories(localStorageDir);
        Path dbFile = getDataFolder().toPath().resolve("sp_database.properties");
        databaseSettingsFile=dbFile;
        databaseSettings = new Properties();
        if (Files.exists(dbFile)) {
            try (Reader r = Files.newBufferedReader(dbFile, StandardCharsets.UTF_8)) { databaseSettings.load(r); }
        } else {
            databaseSettings.setProperty("storage-mode", "auto");
            databaseSettings.setProperty("mariadb-enabled", "false");
            databaseSettings.setProperty("host", "127.0.0.1");
            databaseSettings.setProperty("port", "3306");
            databaseSettings.setProperty("database", "soul_survival");
            databaseSettings.setProperty("username", "soul_survival");
            databaseSettings.setProperty("password", "ALTERAR_AQUI");
            databaseSettings.setProperty("ssl", "false");
            databaseSettings.setProperty("fallback-local", "true");
            databaseSettings.setProperty("mirror-local", "true");
            databaseSettings.setProperty("prefer-local-shadow-once", "false");
            databaseSettings.setProperty("driver-jar", "lib/mariadb-java-client.jar");
            databaseSettings.setProperty("connect-timeout-ms", "5000");
            try (Writer w = Files.newBufferedWriter(dbFile, StandardCharsets.UTF_8)) { databaseSettings.store(w, "SP Framework - armazenamento central"); }
        }
        fallbackLocal = Boolean.parseBoolean(databaseSettings.getProperty("fallback-local", "true"));
        mirrorLocal = Boolean.parseBoolean(databaseSettings.getProperty("mirror-local", "true"));
        preferLocalShadowOnce = Boolean.parseBoolean(databaseSettings.getProperty("prefer-local-shadow-once", "false"));
        String requested = databaseSettings.getProperty("storage-mode", "auto").trim().toLowerCase(Locale.ROOT);
        boolean enabled = Boolean.parseBoolean(databaseSettings.getProperty("mariadb-enabled", "false"));
        if (enabled && !requested.equals("local")) {
            try {
                initMariaDb();
                storageMode = StorageMode.MARIADB;
                storageStatus = "MARIADB";
                return;
            } catch (Exception e) {
                getLogger().log(Level.WARNING, "MariaDB indisponivel; " + (fallbackLocal ? "a usar fallback local." : "fallback desativado."), e);
                if (!fallbackLocal || requested.equals("mariadb-strict")) throw e;
            }
        }
        storageMode = StorageMode.LOCAL;
        storageStatus = enabled ? "LOCAL_FALLBACK" : "LOCAL";
    }

    private void initMariaDb() throws Exception {
        String driverRel = databaseSettings.getProperty("driver-jar", "lib/mariadb-java-client.jar");
        Path driverJar = getDataFolder().toPath().resolve(driverRel).normalize();
        if (!Files.exists(driverJar)) throw new FileNotFoundException("Driver MariaDB em falta: " + driverJar);
        mariaLoader = new URLClassLoader(new URL[]{driverJar.toUri().toURL()}, getClass().getClassLoader());
        Class<?> clazz = Class.forName("org.mariadb.jdbc.Driver", true, mariaLoader);
        mariaDriver = (Driver) clazz.getDeclaredConstructor().newInstance();
        String host = databaseSettings.getProperty("host", "127.0.0.1");
        int port = parseInt(databaseSettings.getProperty("port"), 3306);
        String database = databaseSettings.getProperty("database", "soul_survival");
        boolean ssl = Boolean.parseBoolean(databaseSettings.getProperty("ssl", "false"));
        int timeout = parseInt(databaseSettings.getProperty("connect-timeout-ms"), 5000);
        mariaUrl = "jdbc:mariadb://" + host + ":" + port + "/" + database + "?useUnicode=true&characterEncoding=UTF-8&useSsl=" + ssl + "&connectTimeout=" + timeout;
        mariaProps = new Properties();
        mariaProps.setProperty("user", databaseSettings.getProperty("username", "soul_survival"));
        mariaProps.setProperty("password", databaseSettings.getProperty("password", ""));
        try (Connection c = openDatabaseConnection(); Statement st = c.createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS sp_framework_meta (meta_key VARCHAR(100) PRIMARY KEY, meta_value LONGTEXT NOT NULL, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP)");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS sp_schema_migrations (version INT PRIMARY KEY, description VARCHAR(255) NOT NULL, applied_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS sp_kv (namespace VARCHAR(80) NOT NULL, data_key VARCHAR(191) NOT NULL, data_value LONGTEXT NOT NULL, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, PRIMARY KEY(namespace, data_key))");
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO sp_schema_migrations(version, description) VALUES (?,?)")) {
                ps.setInt(1, STORAGE_SCHEMA_VERSION); ps.setString(2, "SP central key-value storage"); ps.executeUpdate();
            }
            upsertMeta(c, "framework_version", FRAMEWORK_VERSION);
            upsertMeta(c, "storage_schema", Integer.toString(STORAGE_SCHEMA_VERSION));
            lastDatabaseOk = System.currentTimeMillis();
        }
    }

    private void upsertMeta(Connection c, String key, String value) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO sp_framework_meta(meta_key,meta_value) VALUES (?,?) ON DUPLICATE KEY UPDATE meta_value=VALUES(meta_value)")) {
            ps.setString(1,key); ps.setString(2,value); ps.executeUpdate();
        }
    }

    private Connection openDatabaseConnection() throws SQLException {
        if (mariaDriver == null) throw new SQLException("Driver MariaDB nao carregado");
        Connection c = mariaDriver.connect(mariaUrl, mariaProps);
        if (c == null) throw new SQLException("Driver MariaDB recusou a URL");
        return c;
    }

    public synchronized Map<String,String> loadNamespace(String namespace) {
        String ns = safeNamespace(namespace);
        Map<String,String> local = readLocalNamespace(ns);
        if (storageMode != StorageMode.MARIADB) return local;
        try {
            if(preferLocalShadowOnce && !local.isEmpty()){writeDatabaseNamespace(ns,local);return new LinkedHashMap<>(local);}
            Map<String,String> db = readDatabaseNamespace(ns);
            if (db.isEmpty() && !local.isEmpty()) {
                writeDatabaseNamespace(ns, local);
                return new LinkedHashMap<>(local);
            }
            if (!db.isEmpty() && mirrorLocal) writeLocalNamespace(ns, db);
            return db;
        } catch (Exception e) {
            storageStatus = "MARIADB_DEGRADED_LOCAL_SHADOW";
            getLogger().log(Level.WARNING, "Falha a ler namespace " + ns + " na MariaDB. A usar shadow local.", e);
            return local;
        }
    }

    public synchronized boolean replaceNamespace(String namespace, Map<String,String> data) {
        String ns = safeNamespace(namespace);
        Map<String,String> copy = new LinkedHashMap<>();
        if (data != null) data.forEach((k,v) -> { if (k != null && v != null) copy.put(k, v); });
        boolean localOk = true;
        if (mirrorLocal || storageMode == StorageMode.LOCAL) localOk = writeLocalNamespace(ns, copy);
        if (storageMode == StorageMode.MARIADB) {
            try {
                writeDatabaseNamespace(ns, copy);
                storageStatus = "MARIADB";
                return true;
            } catch (Exception e) {
                storageStatus = "MARIADB_DEGRADED_LOCAL_SHADOW";
                getLogger().log(Level.SEVERE, "Falha a guardar namespace " + ns + " na MariaDB.", e);
                return fallbackLocal && localOk;
            }
        }
        return localOk;
    }

    public synchronized boolean putNamespaceValue(String namespace, String key, String value) {
        Map<String,String> m = loadNamespace(namespace); m.put(key, value); return replaceNamespace(namespace, m);
    }
    public synchronized boolean deleteNamespaceValue(String namespace, String key) {
        Map<String,String> m = loadNamespace(namespace); m.remove(key); return replaceNamespace(namespace, m);
    }

    private Map<String,String> readDatabaseNamespace(String ns) throws SQLException {
        Map<String,String> out = new LinkedHashMap<>();
        try (Connection c = openDatabaseConnection(); PreparedStatement ps = c.prepareStatement("SELECT data_key,data_value FROM sp_kv WHERE namespace=? ORDER BY data_key")) {
            ps.setString(1, ns);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.put(rs.getString(1), rs.getString(2)); }
            lastDatabaseOk = System.currentTimeMillis();
        }
        return out;
    }

    private void writeDatabaseNamespace(String ns, Map<String,String> data) throws SQLException {
        try (Connection c = openDatabaseConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement del = c.prepareStatement("DELETE FROM sp_kv WHERE namespace=?")) { del.setString(1,ns); del.executeUpdate(); }
                if (!data.isEmpty()) try (PreparedStatement ins = c.prepareStatement("INSERT INTO sp_kv(namespace,data_key,data_value) VALUES (?,?,?)")) {
                    for (Map.Entry<String,String> e : data.entrySet()) { ins.setString(1,ns); ins.setString(2,e.getKey()); ins.setString(3,e.getValue()); ins.addBatch(); }
                    ins.executeBatch();
                }
                c.commit(); lastDatabaseOk = System.currentTimeMillis();
            } catch (SQLException e) { try { c.rollback(); } catch (SQLException ignored) {} throw e; }
            finally { try { c.setAutoCommit(true); } catch (SQLException ignored) {} }
        }
    }

    private Map<String,String> readLocalNamespace(String ns) {
        Map<String,String> out = new LinkedHashMap<>();
        Path f = localStorageDir.resolve(ns + ".properties");
        if (!Files.exists(f)) return out;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            p.load(r); for (String k : p.stringPropertyNames()) out.put(k, p.getProperty(k));
        } catch (IOException e) { getLogger().log(Level.WARNING, "Falha a ler shadow local " + ns, e); }
        return out;
    }

    private boolean writeLocalNamespace(String ns, Map<String,String> data) {
        Path f = localStorageDir.resolve(ns + ".properties");
        Properties p = new Properties(); data.forEach(p::setProperty);
        try (Writer w = Files.newBufferedWriter(f, StandardCharsets.UTF_8)) { p.store(w, "SP Framework storage shadow - " + ns); return true; }
        catch (IOException e) { getLogger().log(Level.SEVERE, "Falha a escrever shadow local " + ns, e); return false; }
    }

    public synchronized boolean migrateLegacyPropertiesIfEmpty(String namespace, Path legacyFile) {
        if (legacyFile == null || !Files.exists(legacyFile)) return false;
        if (!loadNamespace(namespace).isEmpty()) return false;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(legacyFile, StandardCharsets.UTF_8)) {
            p.load(r); Map<String,String> m = new LinkedHashMap<>(); for (String k : p.stringPropertyNames()) m.put(k,p.getProperty(k));
            if (m.isEmpty()) return false;
            if (!replaceNamespace(namespace,m)) return false;
            Path marker = legacyFile.resolveSibling(legacyFile.getFileName()+".migrated-1.2.0");
            try { Files.copy(legacyFile, marker, StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) {}
            getLogger().info("Migrados " + m.size() + " registos legados para " + namespace + ".");
            return true;
        } catch (Exception e) { getLogger().log(Level.WARNING,"Falha a migrar " + legacyFile,e); return false; }
    }


    private void clearPreferLocalShadowFlag(){
        if(!preferLocalShadowOnce||databaseSettingsFile==null)return;
        preferLocalShadowOnce=false; databaseSettings.setProperty("prefer-local-shadow-once","false");
        try(Writer w=Files.newBufferedWriter(databaseSettingsFile,StandardCharsets.UTF_8)){databaseSettings.store(w,"SP Framework - armazenamento central");}
        catch(IOException e){getLogger().log(Level.WARNING,"Nao foi possivel limpar prefer-local-shadow-once",e);}
        getLogger().info("Restauro shadow local -> MariaDB concluido; prefer-local-shadow-once limpo.");
    }
    private String safeNamespace(String namespace) {
        String ns = namespace == null ? "unknown" : namespace.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]","_");
        if (ns.length() > 80) ns = ns.substring(0,80); return ns;
    }

    private void loadBalances() {
        legacyBalancesFile = getDataFolder().toPath().resolve("balances.properties");
        migrateLegacyPropertiesIfEmpty("economy_balances", legacyBalancesFile);
        Map<String,String> p = loadNamespace("economy_balances");
        balances.clear();
        for (Map.Entry<String,String> e : p.entrySet()) {
            try { balances.put(UUID.fromString(e.getKey()), Double.parseDouble(e.getValue())); } catch (Exception ignored) {}
        }
    }

    public synchronized void saveBalances() {
        Map<String,String> p = new LinkedHashMap<>();
        balances.forEach((uuid, value) -> p.put(uuid.toString(), String.format(Locale.ROOT, "%.2f", value)));
        replaceNamespace("economy_balances", p);
    }

    public boolean databaseActive() { return storageMode == StorageMode.MARIADB; }
    public StorageMode storageMode() { return storageMode; }
    public String storageStatus() { return storageStatus; }
    public long lastDatabaseOk() { return lastDatabaseOk; }
    public synchronized boolean databaseHealthy() {
        if (storageMode != StorageMode.MARIADB) return false;
        try (Connection c = openDatabaseConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT 1")) {
            boolean ok = rs.next() && rs.getInt(1) == 1; if (ok) { lastDatabaseOk = System.currentTimeMillis(); storageStatus="MARIADB"; } return ok;
        } catch (Exception e) { storageStatus="MARIADB_DEGRADED_LOCAL_SHADOW"; return false; }
    }

    public double getBalance(UUID uuid) { return balances.computeIfAbsent(uuid, u -> startingBalance); }
    public synchronized boolean withdraw(UUID uuid, double amount) {
        if (!Double.isFinite(amount) || amount <= 0) return false;
        double current = getBalance(uuid); if (current + 1e-9 < amount) return false;
        balances.put(uuid, round2(current - amount)); saveBalances(); return true;
    }
    public synchronized void deposit(UUID uuid, double amount) {
        if (!Double.isFinite(amount) || amount <= 0) return;
        balances.put(uuid, round2(getBalance(uuid) + amount)); saveBalances();
    }
    public synchronized void setBalance(UUID uuid, double amount) {
        if (!Double.isFinite(amount)) return;
        balances.put(uuid, round2(Math.max(0, amount))); saveBalances();
    }
    public synchronized boolean transfer(UUID from, UUID to, double amount) {
        if (from.equals(to) || amount <= 0 || !Double.isFinite(amount)) return false;
        if (!withdraw(from, amount)) return false; deposit(to, amount); return true;
    }

    public String money(double amount) {
        NumberFormat nf = NumberFormat.getNumberInstance(Locale.forLanguageTag("pt-PT"));
        nf.setMinimumFractionDigits(2); nf.setMaximumFractionDigits(2);
        return settings.getProperty("currency-symbol", "€") + nf.format(amount);
    }
    public String prefix() { return color(settings.getProperty("prefix", "&8[&6SP&8] &7")); }
    public String msg(String text) { return prefix() + color(text); }
    public String color(String text) { return text == null ? "" : text.replace('&', '§'); }
    public String setting(String key, String def) { return settings.getProperty(key, def); }
    public String serverName() { return setting("server-name", "Soul Survival"); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("spcore")) return false;
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("modules")) {
            sender.sendMessage(msg("&6" + FRAMEWORK_NAME + " &7v&f" + FRAMEWORK_VERSION));
            modules().forEach((n,v) -> sender.sendMessage("§8- §f" + n + " §aONLINE §8("+v+")")); return true;
        }
        if (sub.equals("storage")) {
            sender.sendMessage(msg("Storage: &f"+storageStatus+" &8| &7schema: &f"+STORAGE_SCHEMA_VERSION+" &8| &7shadow local: &f"+mirrorLocal));
            if (storageMode==StorageMode.MARIADB) sender.sendMessage(msg("MariaDB health: &f"+(databaseHealthy()?"&aOK":"&cERRO/FALLBACK")+" &8| &7ultimo OK: &f"+(lastDatabaseOk==0?"n/a":new java.util.Date(lastDatabaseOk))));
            return true;
        }
        sender.sendMessage(msg("Framework: &6" + FRAMEWORK_NAME + " &fv" + FRAMEWORK_VERSION + " &8| &7modulos: &f" + modules.size()));
        sender.sendMessage(msg("Storage: &f"+storageStatus+" &8| &7usa &f/spcore modules &7ou &f/spcore storage&7."));
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender s, Command c, String a, String[] args) {
        if (args.length == 1) return List.of("status","modules","storage"); return List.of();
    }

    private static int parseInt(String s, int def) { try { return Integer.parseInt(s); } catch (Exception e) { return def; } }
    private static double parseDouble(String s, double def) { try { return Double.parseDouble(s); } catch (Exception e) { return def; } }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
