package vn.edu.onlineexam.dao;

import java.sql.*;
import java.util.*;
import vn.edu.onlineexam.model.bean.auth.User;

public class AuthDao {
    public User byEmail(Connection c, String email) throws SQLException {
        try (var q = c.prepareStatement("SELECT id,full_name,avatar_url,password_hash,status FROM users WHERE email=? FOR UPDATE")) {
            q.setString(1,email);
            try (var r=q.executeQuery()) {
                if (!r.next()) return null;
                var user=new User();
                user.setId(r.getLong("id"));
                user.setFullName(r.getString("full_name"));
                user.setAvatarUrl(r.getString("avatar_url"));
                user.setPasswordHash(r.getString("password_hash"));
                user.setStatus(r.getString("status"));
                return user;
            }
        }
    }

    public Set<String> roles(Connection c,long id) throws SQLException {
        try (var q=c.prepareStatement("SELECT r.role_code FROM roles r JOIN user_roles ur ON r.id=ur.role_id WHERE ur.user_id=?")) {
            q.setLong(1,id);
            try (var r=q.executeQuery()) {
                Set<String> roles=new HashSet<>();
                while (r.next()) roles.add(r.getString(1));
                return roles;
            }
        }
    }

    public void start(Connection c,long id,String hash) throws SQLException {
        try (var q=c.prepareStatement("INSERT INTO login_sessions(user_id,session_hash,created_at,last_seen_at,expires_at) VALUES(?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),UTC_TIMESTAMP(3)+INTERVAL 8 HOUR)")) {
            q.setLong(1,id); q.setString(2,hash); q.executeUpdate();
        }
        try (var q=c.prepareStatement("UPDATE users SET last_login_at=UTC_TIMESTAMP(3) WHERE id=?")) {
            q.setLong(1,id); q.executeUpdate();
        }
    }

    public Long active(Connection c,String hash) throws SQLException {
        try (var q=c.prepareStatement("SELECT s.user_id FROM login_sessions s JOIN users u ON u.id=s.user_id WHERE s.session_hash=? AND s.revoked_at IS NULL AND s.expires_at>UTC_TIMESTAMP(3) AND s.last_seen_at>UTC_TIMESTAMP(3)-INTERVAL 30 MINUTE AND u.status='ACTIVE' FOR UPDATE")) {
            q.setString(1,hash);
            try (var r=q.executeQuery()) { if (!r.next()) return null; return r.getLong(1); }
        }
    }

    public record ActiveSession(long userId, boolean staleTouch, String fullName, String avatarUrl) {
        public ActiveSession(long userId, boolean staleTouch) {
            this(userId, staleTouch, null, null);
        }
    }

    public ActiveSession activeForUpdate(Connection c, String hash) throws SQLException {
        var q = c.prepareStatement("SELECT s.user_id, u.full_name, u.avatar_url FROM login_sessions s JOIN users u ON u.id=s.user_id WHERE s.session_hash=? AND s.revoked_at IS NULL AND s.expires_at>UTC_TIMESTAMP(3) AND s.last_seen_at>UTC_TIMESTAMP(3)-INTERVAL 30 MINUTE AND u.status='ACTIVE' FOR UPDATE");
        if (q == null) {
            Long fallback = active(c, hash);
            return fallback == null ? null : new ActiveSession(fallback, false, null, null);
        }
        try (q) {
            q.setString(1, hash);
            try (var r = q.executeQuery()) {
                if (!r.next()) return null;
                return new ActiveSession(r.getLong(1), true, r.getString(2), r.getString(3));
            }
        }
    }

    public ActiveSession activeReadOnly(Connection c,String hash) throws SQLException {
        return activeSession(c, hash, false);
    }

    public ActiveSession activeShared(Connection c,String hash) throws SQLException {
        return activeSession(c, hash, true);
    }

    private ActiveSession activeSession(Connection c,String hash,boolean sharedLock) throws SQLException {
        var q = c.prepareStatement("SELECT s.user_id, s.last_seen_at < UTC_TIMESTAMP(3)-INTERVAL 10 SECOND stale, u.full_name, u.avatar_url FROM login_sessions s JOIN users u ON u.id=s.user_id WHERE s.session_hash=? AND s.revoked_at IS NULL AND s.expires_at>UTC_TIMESTAMP(3) AND s.last_seen_at>UTC_TIMESTAMP(3)-INTERVAL 30 MINUTE AND u.status='ACTIVE'" + (sharedLock ? " FOR SHARE" : ""));
        if (q == null) {
            Long fallback = active(c, hash);
            return fallback == null ? null : new ActiveSession(fallback, false, null, null);
        }
        try (q) {
            q.setString(1,hash);
            try (var r=q.executeQuery()) {
                if (!r.next()) return null;
                return new ActiveSession(r.getLong(1), r.getBoolean(2), r.getString(3), r.getString(4));
            }
        }
    }

    public void touch(Connection c,String hash) throws SQLException {
        try (var q=c.prepareStatement("UPDATE login_sessions SET last_seen_at=UTC_TIMESTAMP(3) WHERE session_hash=? AND last_seen_at<UTC_TIMESTAMP(3)-INTERVAL 10 SECOND")) {
            q.setString(1,hash); q.executeUpdate();
        }
    }

    public void revoke(Connection c,String hash) throws SQLException {
        try (var q=c.prepareStatement("UPDATE login_sessions SET revoked_at=UTC_TIMESTAMP(3) WHERE session_hash=? AND revoked_at IS NULL")) {
            q.setString(1,hash); q.executeUpdate();
        }
    }
}
