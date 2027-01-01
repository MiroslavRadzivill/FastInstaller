import com.custom.fastinstaller.InstallErrorHelper;

import java.util.List;

public final class InstallErrorHelperTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) {
        check(InstallErrorHelper.hintFor("INSTALL_FAILED_VERSION_DOWNGRADE", true).contains("-d"), "downgrade ru");
        check(InstallErrorHelper.hintFor("INSTALL_FAILED_DEPRECATED_SDK_VERSION: low", false).contains("bypass-low-target-sdk-block"), "sdk en");
        check(InstallErrorHelper.hintFor("INSTALL_FAILED_TEST_ONLY", true).contains("-t"), "testonly ru");
        check(InstallErrorHelper.hintFor("INSTALL_FAILED_UPDATE_INCOMPATIBLE", false).toLowerCase().contains("signature"), "sig en");
        check(InstallErrorHelper.hintFor("Success", true) == null, "unknown null");
        String out = InstallErrorHelper.explain("INSTALL_FAILED_INSUFFICIENT_STORAGE", true);
        check(out.contains("места") && out.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE"), "explain keeps raw");

        List<String[]> users = InstallErrorHelper.parseUsers(
                "Users:\n\tUserInfo{0:Owner:4c13} running\n\tUserInfo{10:Work profile:1030} running\n\tUserInfo{999:XSpace:4000010}\n");
        check(users.size() == 3, "3 users, got " + users.size());
        check("10".equals(users.get(1)[0]) && "Work profile".equals(users.get(1)[1]), "work profile parsed");
        check("999".equals(users.get(2)[0]), "xspace parsed");

        System.out.println("InstallErrorHelperTest: ALL PASSED (8/8)");
    }
}
