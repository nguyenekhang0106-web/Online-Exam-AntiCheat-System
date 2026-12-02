package vn.edu.onlineexam.service;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.NoSuchElementException;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

/** Private evidence transport. One client per application or migration run. */
final class EvidenceS3 implements AutoCloseable {
    private static final System.Logger LOG=System.getLogger(EvidenceS3.class.getName());
    private final String bucket;
    private final String prefix;
    private final S3Client client;
    private final DefaultCredentialsProvider credentials;

    static EvidenceS3 configured(String environment) {
        if(!"dev".equals(environment) && !"prod".equals(environment))
            throw new IllegalArgumentException("EVIDENCE_S3_ENV must be dev or prod");
        String bucket=System.getenv("AWS_S3_BUCKET"),region=System.getenv("AWS_REGION");
        if(bucket==null || !bucket.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]")
                || region==null || !region.matches("[a-z]{2}-[a-z]+-[0-9]+") || region.startsWith("cn-"))
            throw new IllegalArgumentException("Evidence S3 requires AWS_S3_BUCKET and AWS_REGION");
        if("prod".equals(environment) && java.util.stream.Stream.of(
                System.getenv("AWS_ACCESS_KEY_ID"),System.getenv("AWS_SECRET_ACCESS_KEY"),System.getenv("AWS_SESSION_TOKEN"),
                System.getProperty("aws.accessKeyId"),System.getProperty("aws.secretAccessKey"))
                .anyMatch(value->value!=null && !value.isBlank()))
            throw new IllegalArgumentException("Production evidence requires EC2 role credentials");
        var credentials=DefaultCredentialsProvider.builder().build();
        try{
            var client=S3Client.builder().region(Region.of(region)).credentialsProvider(credentials)
                .endpointOverride(URI.create("https://s3."+region+".amazonaws.com"))
                .overrideConfiguration(c->c.apiCallTimeout(Duration.ofSeconds(4))
                    .apiCallAttemptTimeout(Duration.ofMillis(1600)).retryPolicy(r->r.numRetries(1))).build();
            return new EvidenceS3(bucket,environment,client,credentials);
        }catch(RuntimeException failed){credentials.close();throw failed;}
    }

    EvidenceS3(String bucket,String environment,S3Client client,DefaultCredentialsProvider credentials){
        this.bucket=bucket;
        this.prefix="evidence/"+environment+"/";
        this.client=client;
        this.credentials=credentials;
    }

    String key(String filename){
        if(!EvidenceFiles.isFilename(filename))throw new SecurityException();
        return prefix+filename;
    }

    boolean owns(String key){
        return key.startsWith(prefix) && EvidenceFiles.isFilename(key.substring(prefix.length()));
    }

    private void scope(String key){
        if(!owns(key))throw new SecurityException();
    }

    void put(String key,byte[] jpeg,String sha256)throws IOException{
        scope(key);
        try{
            String checksum=Base64.getEncoder().encodeToString(HexFormat.of().parseHex(sha256));
            client.putObject(r->r.bucket(bucket).key(key).contentType("image/jpeg").cacheControl("private, no-store")
                .serverSideEncryption(ServerSideEncryption.AES256).checksumSHA256(checksum),RequestBody.fromBytes(jpeg));
        }catch(SdkException error){throw unavailable("put",error);}
    }

    byte[] read(String key)throws IOException{
        scope(key);
        try{
            ResponseTransformer<GetObjectResponse,byte[]> bounded=(response,stream)->{
                if(response.contentLength()>EvidenceService.MAX_BYTES){
                    stream.abort();
                    throw new IOException("Evidence exceeds size limit");
                }
                byte[] jpeg=stream.readNBytes(EvidenceService.MAX_BYTES+1);
                if(jpeg.length>EvidenceService.MAX_BYTES){
                    stream.abort();
                    throw new IOException("Evidence exceeds size limit");
                }
                return jpeg;
            };
            return client.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build(),bounded);
        }catch(S3Exception error){
            if(error.statusCode()==404)throw new NoSuchElementException();
            throw unavailable("read",error);
        }catch(SdkException error){throw unavailable("read",error);}
    }

    void delete(String key)throws IOException{
        scope(key);
        try{client.deleteObject(r->r.bucket(bucket).key(key));}
        catch(S3Exception error){if(error.statusCode()!=404)throw unavailable("delete",error);}
        catch(SdkException error){throw unavailable("delete",error);}
    }

    private static IOException unavailable(String operation,SdkException error){
        String status=error instanceof S3Exception s3?"HTTP "+s3.statusCode():error.getClass().getSimpleName();
        LOG.log(System.Logger.Level.WARNING,"Evidence S3 {0} failed ({1})",operation,status);
        return new IOException("Evidence storage unavailable");
    }

    @Override public void close(){
        try{client.close();}
        finally{if(credentials!=null)credentials.close();}
    }
}
