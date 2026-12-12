package io.github.skyshadowhero.fancypad.hooks;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 小窗按钮偏好（隐藏列表 / 顺序列表）的纯解析逻辑。
 *
 * <p>单独抽成不依赖 Android / Xposed 的类，是为了让纯 JVM 单测能直接覆盖：
 * Hook 侧（{@link CaptionHooks}）与设置页（{@code CaptionPage}）必须用同一份解析，
 * 否则「设置页认为按钮在 A 位、菜单里却排在 B 位」这类偏差只会在真机上暴露。
 */
public final class CaptionButtons {

    private CaptionButtons() {
    }

    /** 逗号分隔的 key 列表；去空格、丢空项，保留书写顺序。 */
    public static List<String> parseKeys(String spec) {
        List<String> out = new ArrayList<>();
        if (spec == null) {
            return out;
        }
        for (String part : spec.split(",")) {
            String key = part.trim();
            if (!key.isEmpty()) {
                out.add(key);
            }
        }
        return out;
    }

    /**
     * key 在顺序表里的下标；不在表里（含 null）排最后。
     *
     * <p>未知 key 一律返回 {@code Integer.MAX_VALUE}：相等时 {@code List.sort} 的稳定排序
     * 会让这批按钮保留框架原顺序，不会因为偏好缺项就乱跳位。
     */
    public static int indexOfKey(List<String> order, String key) {
        if (key == null) {
            return Integer.MAX_VALUE;
        }
        int index = order.indexOf(key);
        return index < 0 ? Integer.MAX_VALUE : index;
    }

    /**
     * 把用户存的完整顺序补齐成一份「每个已知 key 恰好一次」的列表。
     *
     * <p>设置页用它还原顺序条：已存但已不在列表里的 key 丢掉；重复 key 去重；
     * 新增的按钮（老版本偏好里没有）按界面定义的自然顺序追加到末尾。
     */
    public static List<String> normalizeOrder(String spec, List<String> knownKeys) {
        LinkedHashSet<String> known = new LinkedHashSet<>();
        if (knownKeys != null) {
            known.addAll(knownKeys);
        }
        Set<String> allowed = new HashSet<>(known);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String key : parseKeys(spec)) {
            if (allowed.contains(key)) {
                out.add(key);
            }
        }
        out.addAll(known);
        return new ArrayList<>(out);
    }
}
