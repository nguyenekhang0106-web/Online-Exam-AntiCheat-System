package vn.edu.onlineexam.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import vn.edu.onlineexam.dao.AttemptDao;
import vn.edu.onlineexam.dao.EvidenceDao;
import vn.edu.onlineexam.util.ConnectionFactory;

/** Operator tool. Dry-run never initializes AWS. Apply uses explicit database and prefix guards. */
public final class EvidenceMigration {
    private EvidenceMigration(){}

    public static void main(String[] args){
        try{
            if(args.length!=4 || !List.of("--dry-run","--apply").contains(args[0])
                    || !List.of("dev","prod").contains(args[1])
                    || !args[2].matches("[a-zA-Z0-9_]{1,64}"))
                throw new IllegalArgumentException("Usage: EvidenceMigration --dry-run|--apply dev|prod database absolute-root");
            Path root=Path.of(args[3]);
            if(!root.isAbsolute() || !Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))
                throw new IllegalArgumentException("An existing absolute evidence directory is required");
            boolean apply="--apply".equals(args[0]);
            if(apply && !("online_exam_"+args[1]).equals(args[2]))
                throw new IllegalArgumentException("For apply, the database name must match the selected environment");
            var jdbc=new JdbcUnitOfWork(ConnectionFactory.fromEnvironment());
            if(!args[2].equals(jdbc.read(c->c.getCatalog())))throw new IllegalArgumentException("Connected database differs from the selected database");
            System.out.printf("mode=%s database=%s prefix=evidence/%s/ root=%s%n",args[0],args[2],args[1],root.normalize());
            try(var service=new EvidenceService(jdbc,root,apply?EvidenceS3.configured(args[1]):null,args[1],apply)){
                if(run(jdbc,new EvidenceFiles(root),apply?service:null)!=0)System.exit(2);
            }
        }catch(IOException | SQLException | SecurityException unavailable){
            System.err.println("Evidence migration stopped: "+unavailable.getClass().getSimpleName());
            System.exit(2);
        }catch(IllegalArgumentException invalid){
            System.err.println(invalid.getMessage());
            System.exit(2);
        }finally{ConnectionFactory.closeAll();}
    }

    static int run(JdbcUnitOfWork jdbc,EvidenceFiles files,EvidenceService destination)throws SQLException,IOException{
        // Only apply takes an OS lock. It serializes migration runs using the app's evidence root.
        if(destination==null)return scan(jdbc,files,null);
        Path lockPath=files.root.resolve(".evidence-migrate.lock");
        var lock=EvidenceFiles.pending(lockPath,true);
        if(lock==null)throw new IOException("Another migration is active");
        try(lock){return scan(jdbc,files,destination);}
    }

    private static int scan(JdbcUnitOfWork jdbc,EvidenceFiles files,EvidenceService destination)throws SQLException{
        var dao=new EvidenceDao();
        long cursor=0;
        int blocked=0;
        while(true){
            long after=cursor;
            List<Map<String,Object>> rows=jdbc.read(c->dao.legacy(c,after));
            if(rows.isEmpty())break;
            for(var row:rows){
                cursor=AttemptDao.num(row,"id");
                String result;
                try{result=inspect(files,destination,row);}
                catch(NoSuchElementException missing){result="MISSING";}
                catch(IOException | SecurityException unavailable){result="UNAVAILABLE";}
                catch(SQLException uncertain){result="DB_ERROR_RETRY";}
                if(!List.of("READY","MIGRATED","EXPIRED","DELETED").contains(result))blocked++;
                System.out.printf("evidence_id=%d %s%n",cursor,result);
            }
        }
        System.out.printf("blocked=%d%n",blocked);
        return blocked;
    }

    private static String inspect(EvidenceFiles files,EvidenceService destination,Map<String,Object> row)throws IOException,SQLException{
        if(row.get("deleted_at")!=null)return "DELETED";
        if(AttemptDao.num(row,"expired")==1)return "EXPIRED";
        String name=(String)row.get("storage_key"),checksum=(String)row.get("sha256");
        long event=AttemptDao.num(row,"event_id");
        if(!EvidenceFiles.isFilename(name) || !name.startsWith(event+"-") || !"image/jpeg".equals(row.get("media_type")))return "INVALID_METADATA";
        byte[] jpeg=files.read(name);
        if(!EvidenceFiles.matches(jpeg,AttemptDao.num(row,"size_bytes"),checksum))return "CHECKSUM_OR_SIZE_MISMATCH";
        if(destination==null)return "READY";
        return destination.migrate(AttemptDao.num(row,"id"),event,name,jpeg,checksum)?"MIGRATED":"CHANGED_RETRY";
    }
}
