package vn.edu.onlineexam.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import vn.edu.onlineexam.model.WarningRule;

/** The caller holds the attempt row lock for ownership changes and protected writes. */
public final class ExamClientLease {
    private ExamClientLease(){}
    public static final class Denied extends IllegalStateException {}

    private static String hash(String value) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }

    public static String ownerHash(String client){
        if(client==null || client.length()!=36 || !UUID.fromString(client).toString().equals(client))throw new IllegalArgumentException();
        return hash(client);
    }

    static String viewTicket(String ownerHash){return hash("view:"+ownerHash);}

    static boolean active(Map<String,Object> row,LocalDateTime now){
        return row.get("client_lease_until") instanceof LocalDateTime expiry && expiry.isAfter(now);
    }

    static boolean owns(Map<String,Object> row,String ref,String client){
        try{return Objects.equals(ref,row.get("client_owner_ref")) && ownerHash(client).equals(row.get("client_owner_hash"));}
        catch(IllegalArgumentException invalid){return false;}
    }

    public static void require(Map<String,Object> row,String ref,String client,LocalDateTime now){
        if(WarningRule.protectedClient(row) && !(active(row,now) && owns(row,ref,client)))throw new Denied();
    }

    static void requireView(Map<String,Object> row,String ref,String ticket,LocalDateTime now){
        if(WarningRule.protectedClient(row) && !(active(row,now) && Objects.equals(ref,row.get("client_owner_ref"))
            && row.get("client_owner_hash") instanceof String owner && viewTicket(owner).equals(ticket)))throw new Denied();
    }

    static void store(Connection c,long attempt,String ref,String owner,LocalDateTime until)throws SQLException{
        try(var p=c.prepareStatement("UPDATE exam_attempts SET client_owner_ref=?,client_owner_hash=?,client_lease_until=? WHERE id=?")){
            p.setString(1,ref);
            p.setString(2,owner);
            p.setObject(3,until);
            p.setLong(4,attempt);
            p.executeUpdate();
        }
    }
}
