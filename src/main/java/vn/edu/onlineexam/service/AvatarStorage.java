package vn.edu.onlineexam.service;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import vn.edu.onlineexam.util.AvatarUrls;

public final class AvatarStorage {
    public static final int MAX_INPUT_BYTES = AvatarImage.MAX_INPUT;
    public static final int MAX_REQUEST_BYTES = MAX_INPUT_BYTES + 16 * 1024;
    private static final System.Logger LOG = System.getLogger(AvatarStorage.class.getName());
    private static AvatarStorage instance;
    private final String environment;
    private final String bucket;
    private final Path local;
    private final DefaultCredentialsProvider credentials;
    private final S3Client s3;

    private AvatarStorage(String mode, String environment) {
        this.environment = environment;
        if ("LOCAL".equals(mode) && "dev".equals(environment)) {
            local = Path.of(System.getProperty("catalina.base"), "private", "avatars");
            bucket = null;
            s3 = null;
            credentials = null;
            return;
        }
        String region = System.getenv("AWS_REGION");
        bucket = System.getenv("AWS_S3_BUCKET");
        if (!"S3".equals(mode) || !("dev".equals(environment) || "prod".equals(environment))
                || bucket == null || !bucket.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]")
                || region == null || !region.matches("[a-z]{2}-[a-z]+-[0-9]+")) {
            throw new IllegalStateException("Avatar storage is not configured");
        }
        local = null;
        credentials = DefaultCredentialsProvider.builder().build();
        try {
            s3 = S3Client.builder().region(Region.of(region)).credentialsProvider(credentials)
                    .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(12))
                            .apiCallAttemptTimeout(Duration.ofSeconds(5))).build();
        } catch (RuntimeException e) {
            credentials.close();
            throw e;
        }
    }

    public static boolean enabled() {
        return !"OFF".equals(mode());
    }

    private static String mode() {
        return Objects.requireNonNullElse(System.getenv("AVATAR_STORAGE"), "OFF").strip();
    }

    static synchronized AvatarStorage configured() {
        if (instance == null) instance = new AvatarStorage(mode(), System.getenv("AVATAR_STORAGE_ENV"));
        return instance;
    }

    String newReference(long user) {
        return AvatarUrls.managedReference(prefix(user) + UUID.randomUUID() + ".jpg");
    }

    private String prefix(long user) {
        return "avatars/" + environment + "/" + user + "/";
    }

    boolean owns(long user, String reference) {
        String key = AvatarUrls.managedKey(reference);
        return key != null && key.startsWith(prefix(user));
    }

    private String requireKey(long user, String reference) {
        if (!owns(user, reference)) throw new SecurityException();
        return AvatarUrls.managedKey(reference);
    }

    private Path localPath(String key) {
        return local.resolve(key.substring("avatars/".length()));
    }

    void put(long user, String reference, byte[] jpeg) throws IOException {
        String key = requireKey(user, reference);
        if (local != null) {
            Path target = localPath(key);
            Files.createDirectories(target.getParent());
            Files.write(target, jpeg, java.nio.file.StandardOpenOption.CREATE_NEW);
            return;
        }
        try {
            s3.putObject(r -> r.bucket(bucket).key(key).contentType("image/jpeg")
                            .cacheControl("private, no-store").serverSideEncryption(ServerSideEncryption.AES256)
                            .overrideConfiguration(c -> c.putHeader("If-None-Match", "*")), RequestBody.fromBytes(jpeg));
        } catch (S3Exception failed) {
            if (failed.statusCode() == 409 || failed.statusCode() == 412) {
                LOG.log(System.Logger.Level.WARNING, "Avatar conditional PUT needs reconciliation for {0}", key);
                throw new java.nio.file.FileAlreadyExistsException("Avatar key conflict");
            }
            throw unavailable("PUT", failed);
        } catch (SdkException failed) { throw unavailable("PUT", failed); }
    }

    byte[] read(long user, String reference) throws IOException {
        String key = requireKey(user, reference);
        try (InputStream body = local != null ? Files.newInputStream(localPath(key), java.nio.file.LinkOption.NOFOLLOW_LINKS)
                : s3.getObject(r -> r.bucket(bucket).key(key))) {
            byte[] data = body.readNBytes(AvatarImage.MAX_OUTPUT + 1);
            if (data.length < 4 || data.length > AvatarImage.MAX_OUTPUT
                    || data[0] != (byte) 0xff || data[1] != (byte) 0xd8) throw new IOException("Invalid avatar object");
            return data;
        } catch (S3Exception failed) {
            if (failed.statusCode() == 404) throw new java.io.FileNotFoundException();
            throw unavailable("GET", failed);
        } catch (SdkException failed) { throw unavailable("GET", failed); }
    }

    void discard(long user, String reference) {
        if (!owns(user, reference)) return;
        String key = AvatarUrls.managedKey(reference);
        try {
            if (local != null) Files.deleteIfExists(localPath(key));
            else s3.deleteObject(r -> r.bucket(bucket).key(key));
        } catch (IOException | SdkException failed) {
            LOG.log(System.Logger.Level.WARNING, "Avatar cleanup needs reconciliation for {0}", key);
        }
    }

    private static IOException unavailable(String operation, SdkException error) {
        Object status = error instanceof S3Exception s3Error ? s3Error.statusCode() : error.getClass().getSimpleName();
        LOG.log(System.Logger.Level.WARNING, "Avatar storage {0} failed ({1})", operation, status);
        return new IOException("Avatar storage unavailable");
    }

    @WebListener
    public static final class Lifecycle implements ServletContextListener {
        @Override public void contextDestroyed(ServletContextEvent event) {
            synchronized (AvatarStorage.class) {
                if (instance != null && instance.s3 != null) {
                    try { instance.s3.close(); }
                    finally { instance.credentials.close(); }
                }
                instance = null;
            }
        }
    }
}
