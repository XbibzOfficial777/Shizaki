package rikka.shizuku.server;

import androidx.annotation.NonNull;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

public class ShizukuConfig {

    public static final int LATEST_VERSION = 3;

    @SerializedName("version")
    public int version = LATEST_VERSION;

    @SerializedName("packages")
    public List<PackageEntry> packages = new ArrayList<>();

    public static class PackageEntry extends ConfigPackageEntry {

        @SerializedName("uid")
        public final int uid;

        @SerializedName("flags")
        public int flags;

        @SerializedName("packages")
        public List<String> packages;

        /**
         * SHA-256 of the signing certificates the grant was made to, hex; null
         * in records written before grants were tied to a signer. Those are
         * filled in at the next attach of a matching package, not trusted
         * blindly forever.
         */
        @SerializedName("signingCertSha256")
        public String signingCertSha256;

        /** Wall-clock deadline of a temporary grant, epoch millis; 0 is permanent. */
        @SerializedName("expiresAtMillis")
        public long expiresAtMillis;

        public boolean isExpired(long nowMillis) {
            return expiresAtMillis > 0 && expiresAtMillis <= nowMillis;
        }

        public PackageEntry(int uid, int flags) {
            this.uid = uid;
            this.flags = flags;
            this.packages = new ArrayList<>();
        }

        @Override
        public boolean isAllowed() {
            return (flags & ConfigManager.FLAG_ALLOWED) != 0;
        }

        @Override
        public boolean isDenied() {
            return (flags & ConfigManager.FLAG_DENIED) != 0;
        }
    }

    public ShizukuConfig() {
    }

    public ShizukuConfig(@NonNull List<PackageEntry> packages) {
        this.version = LATEST_VERSION;
        this.packages = packages;
    }
}
