package com.beta.loyalty.service.storage;

import com.beta.loyalty.config.CloudinaryProperties;
import org.springframework.stereotype.Component;

// Turns a stored image path back into a full delivery URL. DTOs keep calling this
// statically (same as their other static `from(entity)` factories) so switching CDN
// later only means rewriting the body of resolve() here.
@Component
public class ImageUrlResolver {

    private static volatile String cloudName;

    public ImageUrlResolver(CloudinaryProperties props) {
        cloudName = props.cloudName();
    }

    public static String resolve(String imagePath) {
        if (imagePath == null || imagePath.isBlank()) return null;
        return "https://res.cloudinary.com/" + cloudName + "/image/upload/" + imagePath;
    }
}