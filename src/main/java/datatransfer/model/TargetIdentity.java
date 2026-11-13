package datatransfer.model;

import java.util.*;

/**
 * Oracle oturumunun gerçek veritabanı ve schema kimliğini bağlantı takma adından bağımsız taşır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public record TargetIdentity(String dbUniqueName, String dbName, String containerName, String serviceName,
    String sessionUser, String currentSchema, int databaseMajorVersion, String databaseVersion, String driverVersion) {}
