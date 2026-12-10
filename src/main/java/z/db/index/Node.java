package z.db.index;

import z.db.common.Value;

import java.util.List;

/** B+ 树节点抽象。单线程、纯内存、持有父指针以便自底向上再平衡。 */
public abstract class Node {
    protected Node parent;

    public Node parent() {
        return parent;
    }

    public void parent(Node parent) {
        this.parent = parent;
    }

    public abstract boolean isLeaf();

    /** 叶子返回条目数，内部节点返回分隔键数。 */
    public abstract int size();

    /** 叶子返回条目 key 列表（派生），内部节点返回真正的分隔键列表（可变）。 */
    public abstract List<Value> keys();
}
