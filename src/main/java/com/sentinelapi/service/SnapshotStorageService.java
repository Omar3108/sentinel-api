package com.sentinelapi.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Service
public class SnapshotStorageService {

    private static final Logger log = LoggerFactory.getLogger(SnapshotStorageService.class);

    private final S3Client s3Client;
    private final String bucketName;
    private volatile boolean bucketVerified = false;

    public SnapshotStorageService(
            S3Client s3Client,
            @Value("${sentinel.minio.bucket:sentinel-snapshots}") String bucketName) {
        this.s3Client = s3Client;
        this.bucketName = bucketName;
    }

    public String uploadRawHtml(UUID sourceId, String contentHash, String rawHtml) {
        ensureBucketExists();
        String hashPrefix = contentHash.substring(0, Math.min(12, contentHash.length()));
        String key = "snapshots/%s/%d-%s.html".formatted(sourceId, Instant.now().toEpochMilli(), hashPrefix);

        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(bucketName)
                .key(key)
                .contentType("text/html; charset=utf-8")
                .build();

        s3Client.putObject(putRequest, RequestBody.fromString(rawHtml, StandardCharsets.UTF_8));
        log.info("Stored raw snapshot in S3/MinIO bucket={} key={}", bucketName, key);
        return key;
    }

    private void ensureBucketExists() {
        if (bucketVerified) {
            return;
        }
        synchronized (this) {
            if (bucketVerified) {
                return;
            }
            try {
                s3Client.headBucket(HeadBucketRequest.builder().bucket(bucketName).build());
            } catch (NoSuchBucketException e) {
                createBucket();
            } catch (S3Exception e) {
                if (e.statusCode() == 404) {
                    createBucket();
                } else {
                    throw e;
                }
            }
            bucketVerified = true;
        }
    }

    private void createBucket() {
        log.info("Creating S3/MinIO bucket={}", bucketName);
        s3Client.createBucket(CreateBucketRequest.builder().bucket(bucketName).build());
    }
}
