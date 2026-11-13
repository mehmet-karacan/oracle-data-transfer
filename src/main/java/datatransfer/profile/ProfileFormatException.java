package datatransfer.profile;


/**
 * Geçersiz profil dosyasını hassas içerik göstermeden çağıran koda bildirir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class ProfileFormatException extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;
    /** Yalnız hassas veri içermeyen doğrulama mesajını taşır. */
    public ProfileFormatException(String message) { super(message); }
}

