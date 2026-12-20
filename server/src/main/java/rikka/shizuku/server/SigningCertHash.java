package rikka.shizuku.server;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import androidx.annotation.Nullable;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import rikka.shizuku.server.util.Android17Compat;

/**
 * The SHA-256 of a package's signing certificates, as one hex string.
 *
 * A grant is made to an app, not to a UID: UIDs are recycled after uninstall,
 * and a package name can be reinstalled signed by somebody else. Recording
 * this hash when the grant is made and checking it when the client attaches
 * (and when grants are restored at start-up) is what ties the record to the
 * app the user actually approved.
 */
final class SigningCertHash {

    private SigningCertHash() {
    }

    /** The hash for [packageName] in [userId], or null when it cannot be read. */
    @Nullable
    static String of(String packageName, int userId) {
        try {
            long flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo info = Android17Compat.getPackageInfo(packageName, flags, userId);
            if (info == null) return null;

            Signature[] signers;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                if (info.signingInfo == null) return null;
                signers = info.signingInfo.getApkContentsSigners();
            } else {
                @SuppressWarnings("deprecation")
                Signature[] legacy = info.signatures;
                signers = legacy;
            }
            if (signers == null || signers.length == 0) return null;

            List<byte[]> certs = new ArrayList<>();
            for (Signature signer : signers) {
                if (signer != null) certs.add(signer.toByteArray());
            }
            if (certs.isEmpty()) return null;
            // Order is the platform's, not a promise; sort so the same set of
            // signers always hashes the same way.
            Collections.sort(certs, (a, b) -> {
                int shared = Math.min(a.length, b.length);
                for (int i = 0; i < shared; i++) {
                    int diff = (a[i] & 0xff) - (b[i] & 0xff);
                    if (diff != 0) return diff;
                }
                return a.length - b.length;
            });

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (byte[] cert : certs) {
                digest.update((byte) (cert.length >>> 24));
                digest.update((byte) (cert.length >>> 16));
                digest.update((byte) (cert.length >>> 8));
                digest.update((byte) cert.length);
                digest.update(cert);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Throwable tr) {
            return null;
        }
    }
}
