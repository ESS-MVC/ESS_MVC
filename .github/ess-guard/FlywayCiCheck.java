import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;

/** CI launcher only: bound to the disposable hosted MariaDB service, never user DB. */
public class FlywayCiCheck {
    private static final String URL="jdbc:mysql://127.0.0.1:33382/ess_mvc_test?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&allowPublicKeyRetrieval=true&characterEncoding=UTF-8";
    private static final String USER="ess_mvc";
    private static void require(boolean ok,String msg) {
        if(!ok) throw new IllegalStateException(msg);
    }
    private static Flyway flyway(String target,String password) {
        var config=Flyway.configure().dataSource(URL,USER,password)
            .locations("filesystem:src/main/resources/db/migration")
            .validateOnMigrate(true).baselineOnMigrate(false);
        if(target!=null) config.target(target);
        return config.load();
    }
    private static Map<String,Long> rows(Connection c) throws SQLException {
        List<String> names=new ArrayList<>();
        try(PreparedStatement q=c.prepareStatement("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE' AND table_name<>'flyway_schema_history' ORDER BY table_name");
            ResultSet r=q.executeQuery()) {
            while(r.next()) names.add(r.getString(1));
        }
        Map<String,Long> result=new TreeMap<>();
        for(String name:names) {
            require(name.matches("[a-zA-Z0-9_]+"),"Unexpected table identifier");
            try(Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT COUNT(*) FROM `"+name+"`")) {
                require(r.next(),"Missing row count");result.put(name,r.getLong(1));
            }
        }
        return result;
    }
    private static long scalar(Connection c,String q) throws SQLException {
        try(Statement s=c.createStatement();ResultSet r=s.executeQuery(q)) {
            require(r.next(),"No scalar result");return r.getLong(1);
        }
    }
    public static void main(String[] args) throws Exception {
        String scenario=args.length==1?args[0]:"";
        require("true".equals(System.getenv("GITHUB_ACTIONS")) && "github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT")) && "Linux".equals(System.getenv("RUNNER_OS")),
            "Hosted disposable CI only — refuse local/application DB.");
        require(scenario.equals("fresh")||scenario.equals("upgrade-v31"),"Unknown scenario");
        String password=Objects.requireNonNull(System.getenv("ESS_MVC_DB_PASSWORD"));
        Map<String,Long> previous=Map.of();
        try(Connection c=DriverManager.getConnection(URL,USER,password)) {
            require(c.getCatalog().equals("ess_mvc_test") && scalar(c,"SELECT @@port")==3306,"Wrong CI database");
            require(rows(c).isEmpty(),"Expected empty disposable schema");
            require(scalar(c,"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()")==0,"Unexpected pre-existing objects");
            if(scenario.equals("upgrade-v31")) {
                var previousVersion=flyway("31",password); previousVersion.migrate();
                require(previousVersion.info().current().getVersion().getVersion().equals("31"),"Expected V31 before upgrade");
                previous=rows(c); require(previous.size()==27,"Expected 27 V31 business tables");
            }
            var finalVersion=flyway(null,password);
            finalVersion.migrate(); finalVersion.validate();
            require(finalVersion.info().current().getVersion().getVersion().equals("33"),"Expected V33");
            require(scalar(c,"SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND version IS NOT NULL")==32,"Expected 32 successful versioned migrations");
            require(scalar(c,"SELECT COUNT(*) FROM flyway_schema_history WHERE success=0")==0,"Failed flyway migration");
            var result=rows(c);require(result.size()==31,"Expected 31 business tables");
            for(var old:previous.entrySet()) require(Objects.equals(old.getValue(),result.get(old.getKey())),"Existing row count changed: "+old.getKey());
            System.out.println("PASS "+scenario+": V33 / 32 migrations / "+result.size()+" business tables; preserved "+previous.size()+" V31 table counts.");
        }
    }
}
