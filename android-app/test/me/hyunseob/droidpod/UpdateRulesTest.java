package me.hyunseob.droidpod;

final class UpdateRulesTest {
    static void run() {
        String tag = UpdateRules.RELEASES + "/tag/";
        Check.eq("0.8.0", UpdateRules.versionOfRelease(tag + "v0.8.0"), "the version GitHub redirected to");
        Check.eq("10.20.30", UpdateRules.versionOfRelease(tag + "v10.20.30"), "versions with more digits");
        String[] notAReleasePage = {
            null, "", UpdateRules.RELEASES, tag + "0.8.0", tag + "v0.8", tag + "v0.8.0-beta", tag + "v0.8.0/../../x",
            tag + "v0.8.0?x", tag + "v0.8.0\n", tag + "v9999999.0.0",
            "http://github.com/ttokttoki/ttokttok/releases/tag/v0.8.0",
            "https://github.com/evil/ttokttok/releases/tag/v0.8.0",
            "https://github.com.evil.example/ttokttoki/ttokttok/releases/tag/v0.8.0",
            "https://evil.example/?u=" + tag + "v0.8.0",
        };
        for (String u : notAReleasePage) Check.eq("", UpdateRules.versionOfRelease(u), "not a release page: " + u);

        Check.that(UpdateRules.newer("0.8.0", "0.7.19"), "0.8.0 is newer than 0.7.19");
        Check.that(UpdateRules.newer("0.7.20", "0.7.9"), "parts are numbers, not text");
        Check.that(UpdateRules.newer("1.0.0", "0.99.99"), "the first part counts most");
        Check.that(!UpdateRules.newer("0.7.19", "0.7.19"), "the same version is not newer");
        Check.that(!UpdateRules.newer("0.7.18", "0.7.19"), "an older one is not newer");
        for (String odd : new String[] {null, "", "x", "0.8", "0.8.0.1", "v0.8.0"}) {
            Check.that(!UpdateRules.newer(odd, "0.7.19"), "unreadable is never newer: " + odd);
            Check.that(!UpdateRules.newer("0.8.0", odd), "nothing is newer than the unreadable: " + odd);
        }

        Check.eq("ttokttok.apk", UpdateRules.apkName(new String[] {"arm64-v8a", "armeabi-v7a"}),
                "a 64-bit phone gets the 64-bit file");
        Check.eq("ttokttok-armeabi-v7a.apk", UpdateRules.apkName(new String[] {"armeabi-v7a", "armeabi"}),
                "a 32-bit phone gets the 32-bit file");
        String x64 = "ttokttok-x86_64.apk";
        Check.eq(x64, UpdateRules.apkName(new String[] {"x86_64"}), "64-bit x86");
        Check.eq(x64, UpdateRules.apkName(new String[] {"x86_64", "x86", "arm64-v8a", "armeabi-v7a"}),
                "prefer native x86_64 over translated ARM");
        Check.eq("ttokttok.apk", UpdateRules.apkName(new String[] {"arm64-v8a", "x86_64"}),
                "keep Android's ABI order");
        Check.eq("ttokttok-armeabi-v7a.apk", UpdateRules.apkName(new String[] {"x86", "armeabi-v7a"}),
                "skip unsupported ABIs");
        Check.eq("", UpdateRules.apkName(new String[] {"x86", "riscv64"}), "no file for other processors");
        Check.eq("https://github.com/ttokttoki/ttokttok/releases/download/v0.8.0/SHA256SUMS.txt",
                UpdateRules.downloadUrl("0.8.0", UpdateRules.SUMS_FILE), "where a release's files are");

        String a = repeat('a'), b = repeat('B');
        String sums = a + "  ttokttok.apk\n" + b + " *ttokttok-armeabi-v7a.apk\r\nshort  x.apk\n";
        Check.eq("", UpdateRules.sumOf(sums, x64), "no ARM checksum for x86_64");
        Check.eq(repeat('c'), UpdateRules.sumOf(sums + repeat('c') + "  " + x64, x64), "the x86_64 checksum");
        Check.eq(a, UpdateRules.sumOf(sums, "ttokttok.apk"), "the checksum of the file");
        Check.eq(repeat('b'), UpdateRules.sumOf(sums, "ttokttok-armeabi-v7a.apk"), "binary mode, upper case, CRLF");
        Check.eq("", UpdateRules.sumOf(sums, "x.apk"), "a line without a whole checksum does not count");
        Check.eq("", UpdateRules.sumOf(sums, "tok.apk"), "the name has to match in full");
        Check.eq("", UpdateRules.sumOf("", "ttokttok.apk"), "an empty list");
    }

    private static String repeat(char c) {
        return new String(new char[64]).replace('\0', c);
    }
}
