package gui.scene;

import data.LevelDef;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 節點樹的排版計算（純邏輯，沒有任何 GUI 相依，載入時依 levels.json 的 prerequisites 算出）：
 *  - tier（第幾層）= 0（沒有前置條件）或 1 + 所有前置關卡的最大 tier；
 *  - 同一層的節點先依「父節點平均位置」排序（減少連線交叉），再把水平座標均分：第 i 個（0 起算）= (i + 1) / (n + 1)。
 * 新增關卡或分支只要改 levels.json，節點與連線就會自動長出來。
 */
public final class LevelTreeLayout {

    public record Node(LevelDef level, int tier, int index, int tierSize, double fx) {
    }

    public record Edge(String parentId, String childId) {
    }

    private final Map<String, Node> nodes = new LinkedHashMap<>();
    private final List<Edge> edges = new ArrayList<>();
    private int tierCount;
    private int widestTier;

    public LevelTreeLayout(List<LevelDef> levels) {
        Map<String, LevelDef> byId = new LinkedHashMap<>();
        levels.forEach(l -> byId.put(l.id(), l));

        // tier：資料已在載入時檢查過沒有循環，這裡仍用遞迴 + 記憶化，並防止意外循環
        Map<String, Integer> tier = new HashMap<>();
        for (LevelDef l : levels) {
            tierOf(l, byId, tier, new LinkedHashSet<>());
        }
        tierCount = tier.values().stream().mapToInt(Integer::intValue).max().orElse(-1) + 1;

        List<List<LevelDef>> perTier = new ArrayList<>();
        for (int t = 0; t < tierCount; t++) {
            perTier.add(new ArrayList<>());
        }
        for (LevelDef l : levels) {
            perTier.get(tier.get(l.id())).add(l);
        }

        Map<String, Double> fx = new HashMap<>();
        for (int t = 0; t < tierCount; t++) {
            List<LevelDef> row = perTier.get(t);
            if (t > 0) {
                Map<String, Double> bary = new HashMap<>();
                for (LevelDef l : row) {
                    double sum = 0;
                    int n = 0;
                    for (String p : parentsOf(l)) {
                        Double px = fx.get(p);
                        if (px != null) {
                            sum += px;
                            n++;
                        }
                    }
                    bary.put(l.id(), n == 0 ? 0.5 : sum / n);
                }
                row.sort(Comparator.comparingDouble(l -> bary.get(l.id())));      // 穩定排序：同值維持 levels.json 順序
            }
            int n = row.size();
            for (int i = 0; i < n; i++) {
                double x = (i + 1) / (double) (n + 1);
                fx.put(row.get(i).id(), x);
                nodes.put(row.get(i).id(), new Node(row.get(i), t, i, n, x));
            }
            widestTier = Math.max(widestTier, n);
        }
        for (LevelDef l : levels) {
            for (String p : parentsOf(l)) {
                if (byId.containsKey(p)) {
                    edges.add(new Edge(p, l.id()));
                }
            }
        }
    }

    private static List<String> parentsOf(LevelDef l) {
        Set<String> parents = new LinkedHashSet<>();
        l.prerequisiteGroups().forEach(parents::addAll);
        return new ArrayList<>(parents);
    }

    private int tierOf(LevelDef l, Map<String, LevelDef> byId, Map<String, Integer> memo, Set<String> visiting) {
        Integer known = memo.get(l.id());
        if (known != null) {
            return known;
        }
        if (!visiting.add(l.id())) {
            return 0;                                   // 循環保險：載入階段已拒絕過，這裡不再無限遞迴
        }
        int t = 0;
        for (String p : parentsOf(l)) {
            LevelDef parent = byId.get(p);
            if (parent != null) {
                t = Math.max(t, tierOf(parent, byId, memo, visiting) + 1);
            }
        }
        visiting.remove(l.id());
        memo.put(l.id(), t);
        return t;
    }

    public Map<String, Node> nodes() { return nodes; }
    public List<Edge> edges() { return edges; }
    public int tierCount() { return tierCount; }
    public int widestTier() { return widestTier; }
}
