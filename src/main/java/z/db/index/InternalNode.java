package z.db.index;

import z.db.common.Value;

import java.util.ArrayList;
import java.util.List;

/**
 * 内部节点。keys[i] 是 children[i+1] 子树中的最小 key（右子树最小键提升法），
 * 因此路由规则为：找到第一个 keys[i] &gt; key 的位置 i，进入 children[i]。
 */
public final class InternalNode extends Node {
    private final List<Value> keys = new ArrayList<>();
    private final List<Node> children = new ArrayList<>();

    @Override
    public boolean isLeaf() {
        return false;
    }

    @Override
    public int size() {
        return keys.size();
    }

    @Override
    public List<Value> keys() {
        return keys;
    }

    public List<Node> children() {
        return children;
    }

    /** 供测试使用的键路径二分查找，返回应进入的 child 下标 [0, children.size())。 */
    public int childIndex(Value key) {
        int lo = 0;
        int hi = keys.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (keys.get(mid).compareTo(key) <= 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }
}
