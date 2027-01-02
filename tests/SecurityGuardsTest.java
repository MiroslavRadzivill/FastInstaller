import com.custom.fastinstaller.SecurityGuards;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * Zero-dependency unit tests for {@link SecurityGuards}.
 */
public final class SecurityGuardsTest {

    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
        passed++;
    }

    public static void main(String[] args) throws Exception {
        testPinRateLimiter();
        testContentLengthAndFileName();
        testZipSlipProtection();
        testArchiveQuota();
        testUriAndProviderGuards();
        System.out.println("SecurityGuardsTest: ALL " + passed + " assertions PASSED");
    }

    private static void testPinRateLimiter() {
        SecurityGuards.PinRateLimiter lim = new SecurityGuards.PinRateLimiter(3, 60_000L);
        long t = 1_000L;
        check(!lim.verify("123456", "000000", t), "wrong pin rejected 1");
        check(lim.remainingLockoutMs(t) == 0L, "not locked after 1");
        check(!lim.verify("123456", "111111", t), "wrong pin rejected 2");
        check(!lim.verify("123456", "222222", t), "wrong pin rejected 3");
        check(lim.remainingLockoutMs(t) == 60_000L, "locked for 60s after 3 failures");
        check(!lim.verify("123456", "123456", t + 10_000L), "correct pin blocked during lockout");
        check(lim.remainingLockoutMs(t + 60_000L) == 0L, "unlocked after 60s");
        check(lim.verify("123456", "123456", t + 60_000L), "correct pin accepted after lockout");
        check(SecurityGuards.constantTimeEquals("987654", "987654"), "constantTimeEquals match");
        check(!SecurityGuards.constantTimeEquals("987654", "987655"), "constantTimeEquals mismatch");
    }

    private static void testContentLengthAndFileName() {
        check(SecurityGuards.isContentLengthAllowed(-1L, 100L), "unknown content length allowed");
        check(SecurityGuards.isContentLengthAllowed(0L, 100L), "zero content length allowed");
        check(SecurityGuards.isContentLengthAllowed(100L, 100L), "exact limit allowed");
        check(!SecurityGuards.isContentLengthAllowed(101L, 100L), "over limit rejected");
        check(!SecurityGuards.isContentLengthAllowed(-2L, 100L), "negative content length rejected");

        check("app.apk".equals(SecurityGuards.sanitizeUploadName("../../etc/app.apk")), "strips traversal");
        check("upload.apk".equals(SecurityGuards.sanitizeUploadName("")), "blank falls back");
        check("my_app-1.2.apk".equals(SecurityGuards.sanitizeUploadName("my app-1.2.apk")), "spaces sanitized");
    }

    private static void testZipSlipProtection() throws Exception {
        check(SecurityGuards.isSafeEntryName("base.apk"), "simple apk entry safe");
        check(SecurityGuards.isSafeEntryName("Android/obb/com.game/main.obb"), "nested obb entry safe");
        check(!SecurityGuards.isSafeEntryName("../evil.apk"), "dotdot rejected");
        check(!SecurityGuards.isSafeEntryName("a/../../evil.apk"), "nested dotdot rejected");
        check(!SecurityGuards.isSafeEntryName("/abs/evil.apk"), "leading slash rejected");
        check(!SecurityGuards.isSafeEntryName("C:\\win\\evil.apk"), "drive path rejected");
        check(!SecurityGuards.isSafeEntryName("a\0b.apk"), "nul byte rejected");

        File tmp = Files.createTempDirectory("fi_guard_test").toFile();
        try {
            check(SecurityGuards.isSafeArchiveTarget(tmp, "split_arm64.apk"), "target inside dir safe");
            check(!SecurityGuards.isSafeArchiveTarget(tmp, "../outside.apk"), "target outside dir blocked");
        } finally {
            tmp.delete();
        }
    }

    private static void testArchiveQuota() throws Exception {
        SecurityGuards.ArchiveQuota q = new SecurityGuards.ArchiveQuota(2, 100L);
        q.recordEntry("base.apk");
        q.addBytes(60L);
        q.recordEntry("split.apk");
        q.addBytes(40L);

        boolean threwCount = false;
        try {
            q.recordEntry("third.apk");
        } catch (IOException expected) {
            threwCount = true;
        }
        check(threwCount, "entry count cap enforced");

        boolean threwBytes = false;
        try {
            q.addBytes(1L);
        } catch (IOException expected) {
            threwBytes = true;
        }
        check(threwBytes, "byte quota cap enforced");

        boolean threwTraversal = false;
        try {
            new SecurityGuards.ArchiveQuota(10, 100L).recordEntry("../bad.apk");
        } catch (IOException expected) {
            threwTraversal = true;
        }
        check(threwTraversal, "unsafe entry rejected by quota");
    }

    private static void testUriAndProviderGuards() {
        check(SecurityGuards.isLocalInstallScheme("content"), "content scheme allowed");
        check(SecurityGuards.isLocalInstallScheme("FILE"), "file scheme case-insensitive allowed");
        check(!SecurityGuards.isLocalInstallScheme("https"), "https rejected for intercept");
        check(!SecurityGuards.isLocalInstallScheme("http"), "http rejected for intercept");
        check(!SecurityGuards.isLocalInstallScheme("market"), "market rejected for intercept");
        check(!SecurityGuards.isLocalInstallScheme(null), "null scheme rejected");

        check(SecurityGuards.isWebScheme("https"), "https is web scheme");
        check(SecurityGuards.isWebScheme("HTTP"), "http is web scheme");
        check(!SecurityGuards.isWebScheme("content"), "content is not web scheme");

        check(SecurityGuards.hasInstallableExtension("/Download/KernelSU.apk"), "apk ext matched");
        check(SecurityGuards.hasInstallableExtension("/Download/GrantToast.ZIP"), "zip ext case-insensitive matched");
        check(!SecurityGuards.hasInstallableExtension("/Download/readme.txt"), "txt ext rejected");

        check("/storage/emulated/0/Download/LSP_Store/LSP-Store-1.19.0.apk".equals(
                SecurityGuards.extractStoragePathFromProviderPath(
                        "/root/storage/emulated/0/Download/LSP_Store/LSP-Store-1.19.0.apk")),
                "rootexplorer provider path extracted");
        check("/storage/emulated/0/Download/app.apk".equals(
                SecurityGuards.extractStoragePathFromProviderPath("/files/sdcard/Download/app.apk")),
                "sdcard provider path normalized");
        check(SecurityGuards.extractStoragePathFromProviderPath("/root/data/data/com.foo/a.apk") == null,
                "data path rejected");
        check(SecurityGuards.extractStoragePathFromProviderPath("/root/storage/emulated/0/../../etc/passwd") == null,
                "traversal rejected");
    }
}
