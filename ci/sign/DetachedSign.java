import com.android.apksig.ApkSigner;
import com.android.apksig.SigningCertificateLineage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.security.InvalidKeyException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.PublicKey;
import java.security.Security;
import java.security.SignatureException;
import java.security.SignatureSpi;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Signs an APK with a key that is not on this machine. It signs as _build.yml does (the test key for old Androids, the
 * app's own key with the hand-over file for Android 9 and newer), but where the own key is needed it prints the bytes to
 * sign ("TO-SIGN base64") and stops; run again with the answer in the signatures file ("sha512-hex base64" per line) and
 * it writes the APK. The bytes are the APK's digests, the certificate and the hand-over: nothing secret.
 *
 * Usage: java -cp apksigner.jar DetachedSign.java in.apk out.apk testkey.p12 own.x509.pem own.lineage signatures.txt
 */
public class DetachedSign {
    static final Map<String, byte[]> KNOWN = new HashMap<>();
    static boolean asked = false;

    public static class FarKey implements PrivateKey {
        public String getAlgorithm() { return "RSA"; }
        public String getFormat() { return null; }
        public byte[] getEncoded() { return null; }
    }

    public static class FarSignature extends SignatureSpi {
        private ByteArrayOutputStream data;
        protected void engineInitVerify(PublicKey k) throws InvalidKeyException { throw new InvalidKeyException("signs only"); }
        protected void engineInitSign(PrivateKey k) throws InvalidKeyException { if (!(k instanceof FarKey)) throw new InvalidKeyException("not the far key"); data = new ByteArrayOutputStream(); }
        protected void engineUpdate(byte b) { data.write(b); }
        protected void engineUpdate(byte[] b, int off, int len) { data.write(b, off, len); }
        protected byte[] engineSign() throws SignatureException {
            try {
                byte[] d = data.toByteArray();
                StringBuilder hex = new StringBuilder();
                for (byte x : MessageDigest.getInstance("SHA-512").digest(d)) hex.append(String.format("%02x", x));
                byte[] sig = KNOWN.get(hex.toString());
                if (sig != null) return sig;
                asked = true;
                System.out.println("TO-SIGN " + Base64.getEncoder().encodeToString(d));
                throw new SignatureException("needs the far key's answer for " + hex);
            } catch (java.security.NoSuchAlgorithmException e) { throw new SignatureException(e); }
        }
        protected boolean engineVerify(byte[] s) { return false; }
        @Deprecated protected void engineSetParameter(String p, Object v) { }
        @Deprecated protected Object engineGetParameter(String p) { return null; }
    }

    public static class Far extends Provider {
        public Far() {
            super("Far", 1.0, "a key somewhere else");
            // apksig takes SHA-512 for keys over 3072 bits.
            putService(new Service(this, "Signature", "SHA512withRSA", FarSignature.class.getName(), null, Collections.singletonMap("SupportedKeyClasses", FarKey.class.getName())) {
                @Override public Object newInstance(Object p) { return new FarSignature(); }
            });
        }
    }

    public static void main(String[] a) throws Exception {
        File in = new File(a[0]), out = new File(a[1]), answers = new File(a[5]);
        if (answers.isFile()) for (String l : Files.readAllLines(answers.toPath())) { String[] p = l.trim().split("\\s+"); if (p.length == 2) KNOWN.put(p[0], Base64.getDecoder().decode(p[1])); }
        Security.insertProviderAt(new Far(), 1);
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (FileInputStream f = new FileInputStream(a[2])) { ks.load(f, "android".toCharArray()); }
        ApkSigner.SignerConfig old = new ApkSigner.SignerConfig.Builder("testkey", (PrivateKey) ks.getKey("testkey", "android".toCharArray()), Collections.singletonList((X509Certificate) ks.getCertificate("testkey"))).build();
        X509Certificate own = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(Files.readAllBytes(new File(a[3]).toPath())));
        ApkSigner.SignerConfig next = new ApkSigner.SignerConfig.Builder("own", new FarKey(), Collections.singletonList(own)).build();
        ApkSigner.Builder b = new ApkSigner.Builder(Arrays.asList(old, next)).setInputApk(in).setOutputApk(out)
            .setMinSdkVersion(26).setV1SigningEnabled(true).setV2SigningEnabled(true).setV3SigningEnabled(true).setV4SigningEnabled(false)
            .setSigningCertificateLineage(SigningCertificateLineage.readFromFile(new File(a[4])));
        // Newer tools would only use the new key from Android 13 on, in a block of its own.
        try { ApkSigner.Builder.class.getMethod("setMinSdkVersionForRotation", int.class).invoke(b, 28); } catch (NoSuchMethodException e) { System.out.println("older apksig: the new key counts from Android 9 on"); }
        try {
            b.build().sign();
        } catch (Exception e) {
            out.delete();
            if (asked) { System.out.println("WAITING for the signature"); System.exit(3); }
            throw e;
        }
        System.out.println("SIGNED " + out);
    }
}
