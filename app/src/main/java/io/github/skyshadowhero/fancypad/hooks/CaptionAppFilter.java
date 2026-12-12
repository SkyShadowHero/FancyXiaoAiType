package io.github.skyshadowhero.fancypad.hooks;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 「始终显示新窗口」的应用名单判定（纯 JVM，可单测）。
 *
 * <p>白名单：只有名单中的应用才补按钮，**空名单谁都不生效**；
 * 黑名单：名单中的应用不补，空名单不排除任何应用。
 * 拿不到当前包名时：白名单拒绝（宁可少补），黑名单放行（无法排除就算了）。
 */
public final class CaptionAppFilter {

    private CaptionAppFilter() {
    }

    /** 偏好里的包名列表：兼容换行与逗号分隔，去空、去重。 */
    public static List<String> parsePackages(String spec) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (spec == null) {
            return new ArrayList<>();
        }
        for (String part : spec.split("[\n,]")) {
            String pkg = part.trim();
            if (!pkg.isEmpty()) {
                out.add(pkg);
            }
        }
        return new ArrayList<>(out);
    }

    /** 当前应用是否应该获得模块补出来的「新窗口」按钮。 */
    public static boolean allowed(boolean whitelistMode, String spec, String pkg) {
        List<String> packages = parsePackages(spec);
        if (whitelistMode) {
            return pkg != null && packages.contains(pkg);
        }
        return pkg == null || !packages.contains(pkg);
    }
}
