package com.sentinelapi.model.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

public record CreateSourceRequest(
        @NotBlank(message = "name is required")
        @Size(max = 150, message = "name must not exceed 150 characters")
        String name,

        @NotBlank(message = "url is required")
        @URL(message = "url must be a valid HTTP/HTTPS URL")
        @Size(max = 2048, message = "url must not exceed 2048 characters")
        String url,

        @Size(max = 255, message = "cssSelector must not exceed 255 characters")
        String cssSelector,

        @Min(value = 1, message = "checkIntervalMinutes must be at least 1")
        @Max(value = 10080, message = "checkIntervalMinutes must not exceed 10080 (7 days)")
        Integer checkIntervalMinutes,

        @Size(max = 2000, message = "filterCriteria must not exceed 2000 characters")
        String filterCriteria,

        @Min(value = 1, message = "maxAgeDays must be at least 1")
        @Max(value = 90, message = "maxAgeDays must not exceed 90")
        Integer maxAgeDays
) {

    public CreateSourceRequest(String name, String url, String cssSelector, Integer checkIntervalMinutes) {
        this(name, url, cssSelector, checkIntervalMinutes, null, 7);
    }
}
