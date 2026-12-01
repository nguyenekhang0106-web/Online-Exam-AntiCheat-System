package vn.edu.onlineexam.service;

import java.net.URI;
import java.time.Duration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

final class QuestionMediaS3 implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(QuestionMediaS3.class.getName());
    private final String bucket;
    private final DefaultCredentialsProvider credentials;
    private final S3Client client;
    private final S3Presigner presigner;

    static QuestionMediaS3 configured() throws QuestionMedia.Unavailable {
        String bucket = System.getenv("AWS_S3_BUCKET"), region = System.getenv("AWS_REGION");
        if (bucket == null || !bucket.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]")
                || region == null || !region.matches("[a-z]{2}-[a-z]+-[0-9]+") || region.startsWith("cn-")) {
            LOG.log(System.Logger.Level.WARNING, "Question media S3 bucket or region is missing/invalid");
            throw new QuestionMedia.Unavailable();
        }
        try { return new QuestionMediaS3(bucket, region); }
        catch (SdkException | IllegalArgumentException failure) { throw failure("configure", failure); }
    }

    private QuestionMediaS3(String bucket, String regionId) {
        this.bucket = bucket;
        var region = Region.of(regionId);
        var endpoint = URI.create("https://s3." + regionId + ".amazonaws.com");
        credentials = DefaultCredentialsProvider.builder().build();
        S3Client opened = null;
        try {
            opened = S3Client.builder().region(region).endpointOverride(endpoint).credentialsProvider(credentials)
                    .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(20))
                            .apiCallAttemptTimeout(Duration.ofSeconds(8))).build();
            presigner = S3Presigner.builder().region(region).endpointOverride(endpoint).credentialsProvider(credentials).build();
            client = opened;
        } catch (RuntimeException failure) {
            try { if (opened != null) opened.close(); }
            finally { credentials.close(); }
            throw failure;
        }
    }

    static String newObjectKey(String id) throws QuestionMedia.Unavailable {
        String validation = System.getenv("QUESTION_MEDIA_S3_VALIDATION_ID");
        if (validation == null) return "questions/" + id;
        String jdbc = System.getenv("DB_URL");
        if (jdbc == null || !jdbc.matches("jdbc:mysql://127\\.0\\.0\\.1:13367/role_test_[0-9a-f]{32}")
                || !validation.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new QuestionMedia.Unavailable();
        }
        return "questions/_validation/" + validation + "/" + id;
    }

    void put(String key, QuestionMedia.Upload upload) throws QuestionMedia.Unavailable {
        try {
            client.putObject(r -> r.bucket(bucket).key(key).contentType(upload.type())
                            .cacheControl("private, no-store").serverSideEncryption(ServerSideEncryption.AES256)
                            .overrideConfiguration(c -> {
                                if(upload.size()>QuestionMedia.MAX_IMAGE_BYTES)
                                    c.apiCallTimeout(Duration.ofSeconds(60)).apiCallAttemptTimeout(Duration.ofSeconds(45));
                            }),
                    RequestBody.fromFile(upload.file()));
        } catch (SdkException failure) { throw failure("PutObject", failure); }
    }

    String sign(String key, Duration validity) throws QuestionMedia.Unavailable {
        try {
            var signed = presigner.presignGetObject(r -> r.signatureDuration(validity)
                    .getObjectRequest(g -> g.bucket(bucket).key(key).responseCacheControl("private, no-store")));
            if (!signed.isBrowserExecutable()) throw new QuestionMedia.Unavailable();
            return signed.url().toExternalForm();
        } catch (SdkException | IllegalArgumentException failure) { throw failure("presign GET", failure); }
    }

    void delete(String key) throws QuestionMedia.Unavailable {
        try { client.deleteObject(r -> r.bucket(bucket).key(key)); }
        catch (SdkException failure) { throw failure("DeleteObject", failure); }
    }

    private static QuestionMedia.Unavailable failure(String operation, RuntimeException error) {
        String state = error instanceof S3Exception s3 ? "HTTP " + s3.statusCode() : error.getClass().getSimpleName();
        LOG.log(System.Logger.Level.WARNING, "Question media S3 {0} failed ({1})", operation, state);
        return new QuestionMedia.Unavailable();
    }

    @Override public void close() {
        try { presigner.close(); }
        finally { try { client.close(); } finally { credentials.close(); } }
    }
}
