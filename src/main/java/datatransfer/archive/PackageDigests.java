package datatransfer.archive;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;

/**
 * Oracle Data Transfer şifreli dosya ve parça baytlarının SHA-256 özetlerini hesaplar.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class PackageDigests {
    static MessageDigest newDigest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException error){throw new IllegalStateException(error);}}
    static String sha256(byte[] bytes){return HexFormat.of().formatHex(newDigest().digest(bytes));}
    static String sha256(Path path)throws IOException {
        var digest=newDigest();try(var input=new DigestInputStream(Files.newInputStream(path),digest)){input.transferTo(OutputStream.nullOutputStream());}return HexFormat.of().formatHex(digest.digest());
    }
}
