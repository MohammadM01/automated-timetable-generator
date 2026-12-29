package io.github.mohammadm01.ismtimetables.schoolimport.domain;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configurable security and resource guardrails for XLSX import parsing.
 */
@ConfigurationProperties(prefix = "ism.import")
public record ImportSecurityLimits(
        long maxFileBytes,
        long maxDecompressedBytes,
        int maxSheets,
        int maxRowsPerSheet,
        int maxColsPerSheet,
        long maxProcessingMs,
        int batchTtlMinutes
) {
    public static ImportSecurityLimits defaults() {
        return new ImportSecurityLimits(
                5L * 1024 * 1024,   // 5 MB compressed XLSX
                25L * 1024 * 1024,  // 25 MB decompressed XML cap (zip-bomb defense)
                20,                 // max sheets
                5_000,              // max data rows per sheet
                64,                 // max columns per sheet
                15_000L,            // 15s parse budget
                60                  // 60-minute staging TTL
        );
    }

    public ImportSecurityLimits {
        if (maxFileBytes <= 0) maxFileBytes = 5L * 1024 * 1024;
        if (maxDecompressedBytes <= 0) maxDecompressedBytes = 25L * 1024 * 1024;
        if (maxSheets <= 0) maxSheets = 20;
        if (maxRowsPerSheet <= 0) maxRowsPerSheet = 5_000;
        if (maxColsPerSheet <= 0) maxColsPerSheet = 64;
        if (maxProcessingMs <= 0) maxProcessingMs = 15_000L;
        if (batchTtlMinutes <= 0) batchTtlMinutes = 60;
    }
}
