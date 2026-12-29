import java.sql.DriverManager;

/** CI preparation only. Use the driver shipped with the distribution to select the extension ABI. */
class InstallDuckDbSpatial {
    public static void main(String[] args) throws Exception {
        try (var db = DriverManager.getConnection("jdbc:duckdb:"); var sql = db.createStatement()) {
            sql.execute("INSTALL spatial FROM core");
            sql.execute("LOAD spatial");
        }
    }
}
