package com.beta.loyalty.service.storage;

import org.springframework.web.multipart.MultipartFile;

public interface ImageStorageService {

    // returns the stored path (not a full URL) - that's what gets persisted in the DB
    String upload(MultipartFile file, String folder);

    void delete(String path);
}