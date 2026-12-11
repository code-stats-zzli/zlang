package z.db.index;

import z.db.common.Value;
import z.db.common.ZdbException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

/**
 * 单线程、纯内存 B+ 树。
 *
 * <ul>
 *   <li>阶数固定 MAX_KEYS = 4（便于用小数据集触发所有分裂/合并边界）；</li>
 *   <li>叶子最少 2 条，内部节点最少 1 个分隔键（即最少 2 个孩子）；</li>
 *   <li>叶子通过 next 指针串成链表，范围扫描只需一次定位 + 顺序遍历；</li>
 *   <li>插入覆盖相同 key；删除采用"先借后并"，自底向上修正父节点分隔键。</li>
 * </ul>
 *
 * <p>本类不持有锁。并发安全由上层表级锁保证。</p>
 */
public final class BPlusTree {
    /** 每个节点最多 4 个 key；叶子最多 4 条记录，内部节点最多 5 个孩子。 */
    public static final int MAX_KEYS = 4;
    private static final int LEAF_MIN_KEYS = 2;
    private static final int INTERNAL_MIN_KEYS = 1;

    private Node root;
    private LeafNode firstLeaf;
    private int size;

    // ------------------------------------------------------------------ 对外接口

    /** 插入或覆盖一个 key。 */
    public void insert(Value key, Object value) {
        if (root == null) {
            root = new LeafNode();
            firstLeaf = (LeafNode) root;
        }
        LeafNode leaf = findLeaf(key);
        if (leaf.put(key, value)) {
            size++;
            if (leaf.size() > MAX_KEYS) {
                splitLeaf(leaf);
            }
        }
    }

    /** 精确查找，不存在返回 null。 */
    public Object search(Value key) {
        if (root == null) {
            return null;
        }
        return findLeaf(key).get(key);
    }

    /** [from, to] 闭区间扫描；任一边界为 null 表示无界。 */
    public List<Object> rangeScan(Value from, Value to) {
        List<Object> result = new ArrayList<>();
        if (root == null) {
            return result;
        }
        LeafNode leaf = from == null ? firstLeaf : findLeaf(from);
        while (leaf != null) {
            for (LeafNode.Entry e : leaf.entries()) {
                if (from != null && e.key().compareTo(from) < 0) {
                    continue;
                }
                if (to != null && e.key().compareTo(to) > 0) {
                    return result;
                }
                result.add(e.value());
            }
            leaf = leaf.next();
        }
        return result;
    }

    /** 全表有序扫描。 */
    public List<Object> scan() {
        return rangeScan(null, null);
    }

    /** 删除 key，返回是否真的删掉了一条。 */
    public boolean delete(Value key) {
        if (root == null) {
            return false;
        }
        LeafNode leaf = findLeaf(key);
        if (!leaf.remove(key)) {
            return false;
        }
        size--;
        // 删除叶子最小键会改变其所有祖先的"右子树最小键"分隔键，需自底向上同步。
        // 叶子变空时最小值暂未定义，交给 rebalance 的借位/合并后再修正。
        if (leaf.size() > 0) {
            fixSeparators(leaf);
        }
        rebalance(leaf);
        return true;
    }

    public int size() {
        return size;
    }

    public void clear() {
        root = null;
        firstLeaf = null;
        size = 0;
    }

    // ------------------------------------------------------------------ 定位

    private LeafNode findLeaf(Value key) {
        Node node = root;
        while (!node.isLeaf()) {
            InternalNode internal = (InternalNode) node;
            node = internal.children().get(internal.childIndex(key));
        }
        return (LeafNode) node;
    }

    // ------------------------------------------------------------------ 插入与分裂

    private void splitLeaf(LeafNode leaf) {
        LeafNode right = new LeafNode();
        leaf.moveTailTo(right, leaf.size() / 2);
        right.next(leaf.next());
        leaf.next(right);
        right.parent(leaf.parent());
        insertIntoParent(leaf, right.entries().get(0).key(), right);
    }

    private void insertIntoParent(Node left, Value promoteKey, Node right) {
        if (left == root) {
            InternalNode newRoot = new InternalNode();
            newRoot.keys().add(promoteKey);
            newRoot.children().add(left);
            newRoot.children().add(right);
            left.parent(newRoot);
            right.parent(newRoot);
            root = newRoot;
            return;
        }
        InternalNode parent = (InternalNode) left.parent();
        int idx = parent.children().indexOf(left);
        parent.keys().add(idx, promoteKey);
        parent.children().add(idx + 1, right);
        right.parent(parent);
        if (parent.size() > MAX_KEYS) {
            splitInternal(parent);
        }
    }

    private void splitInternal(InternalNode node) {
        int mid = node.keys().size() / 2;
        Value promote = node.keys().get(mid);
        InternalNode right = new InternalNode();
        for (int i = mid + 1; i < node.keys().size(); i++) {
            right.keys().add(node.keys().get(i));
        }
        for (int i = mid + 1; i < node.children().size(); i++) {
            Node child = node.children().get(i);
            right.children().add(child);
            child.parent(right);
        }
        while (node.keys().size() > mid) {
            node.keys().remove(node.keys().size() - 1);
        }
        while (node.children().size() > mid + 1) {
            node.children().remove(node.children().size() - 1);
        }
        right.parent(node.parent());
        insertIntoParent(node, promote, right);
    }

    // ------------------------------------------------------------------ 删除与再平衡

    private void rebalance(Node node) {
        while (node != root) {
            int minimum = node.isLeaf() ? LEAF_MIN_KEYS : INTERNAL_MIN_KEYS;
            if (node.size() >= minimum) {
                return; // 每层都要重新检查：合并后父节点可能已不再下溢
            }
            InternalNode parent = (InternalNode) node.parent();
            int idx = parent.children().indexOf(node);
            Node leftSibling = idx > 0 ? parent.children().get(idx - 1) : null;
            Node rightSibling = idx + 1 < parent.children().size() ? parent.children().get(idx + 1) : null;

            if (node.isLeaf()) {
                if (rightSibling != null && rightSibling.size() > LEAF_MIN_KEYS) {
                    borrowFromRightLeaf((LeafNode) node, (LeafNode) rightSibling, parent, idx);
                    return;
                }
                if (leftSibling != null && leftSibling.size() > LEAF_MIN_KEYS) {
                    borrowFromLeftLeaf((LeafNode) node, (LeafNode) leftSibling, parent, idx);
                    fixSeparators(node);
                    return;
                }
            } else {
                if (rightSibling != null && rightSibling.size() > INTERNAL_MIN_KEYS) {
                    borrowFromRightInternal((InternalNode) node, (InternalNode) rightSibling, parent, idx);
                    fixSeparators(node);
                    return;
                }
                if (leftSibling != null && leftSibling.size() > INTERNAL_MIN_KEYS) {
                    borrowFromLeftInternal((InternalNode) node, (InternalNode) leftSibling, parent, idx);
                    fixSeparators(node);
                    return;
                }
            }

            if (rightSibling != null) {
                merge(node, rightSibling, parent, idx);
            } else if (leftSibling != null) {
                merge(leftSibling, node, parent, idx - 1);
            }
            fixSeparators(parent);
            node = parent;
        }

        if (root instanceof InternalNode && ((InternalNode) root).children().size() == 1) {
            root = ((InternalNode) root).children().get(0);
            root.parent(null);
        }
        if (root != null && root.isLeaf()) {
            firstLeaf = (LeafNode) root;
        }
    }

    /** 自底向上修正祖先节点中的分隔键：keys[i] 必须等于 children[i+1] 的最小 key。 */
    private void fixSeparators(Node node) {
        while (node.parent() != null) {
            InternalNode parent = (InternalNode) node.parent();
            int idx = parent.children().indexOf(node);
            if (idx > 0 && node.size() > 0) {
                Value min = minKey(node);
                if (parent.keys().get(idx - 1).compareTo(min) != 0) {
                    parent.keys().set(idx - 1, min);
                }
            }
            node = parent;
        }
    }

    /** node 从右兄弟借第一个条目；父节点分隔键改为右兄弟新的最小 key。 */
    private void borrowFromRightLeaf(LeafNode node, LeafNode right, InternalNode parent, int idx) {
        LeafNode.Entry entry = right.entries().remove(0);
        node.entries().add(entry);
        parent.keys().set(idx, right.entries().get(0).key());
        fixSeparators(node);
    }

    /** node 从左兄弟借最后一个条目；父节点分隔键改为 node 新的最小 key。 */
    private void borrowFromLeftLeaf(LeafNode node, LeafNode left, InternalNode parent, int idx) {
        LeafNode.Entry entry = left.entries().remove(left.entries().size() - 1);
        node.entries().add(0, entry);
        parent.keys().set(idx - 1, entry.key());
    }

    private void borrowFromRightInternal(InternalNode node, InternalNode right, InternalNode parent, int idx) {
        Node child = right.children().remove(0);
        child.parent(node);
        node.children().add(child);
        node.keys().add(parent.keys().get(idx));
        parent.keys().set(idx, right.keys().remove(0));
    }

    private void borrowFromLeftInternal(InternalNode node, InternalNode left, InternalNode parent, int idx) {
        Node child = left.children().remove(left.children().size() - 1);
        child.parent(node);
        node.children().add(0, child);
        node.keys().add(0, parent.keys().get(idx - 1));
        parent.keys().set(idx - 1, left.keys().remove(left.keys().size() - 1));
    }

    /** 把 right 并入 left，并删除父节点中两者的分隔键。 */
    private void merge(Node left, Node right, InternalNode parent, int sepIdx) {
        if (left.isLeaf()) {
            LeafNode ll = (LeafNode) left;
            LeafNode rl = (LeafNode) right;
            ll.entries().addAll(rl.entries());
            ll.next(rl.next());
        } else {
            InternalNode li = (InternalNode) left;
            InternalNode ri = (InternalNode) right;
            li.keys().add(parent.keys().get(sepIdx));
            li.keys().addAll(ri.keys());
            for (Node child : ri.children()) {
                child.parent(li);
                li.children().add(child);
            }
        }
        parent.keys().remove(sepIdx);
        parent.children().remove(sepIdx + 1);
        right.parent(null);
    }

    // ------------------------------------------------------------------ 诊断

    /** 校验所有 B+ 树不变量；测试用，失败抛异常。 */
    public void validate() {
        if (root == null) {
            if (size != 0 || firstLeaf != null) {
                throw new ZdbException("空树但 size/firstLeaf 不一致");
            }
            return;
        }
        int[] depth = {-1};
        LeafNode[] prev = {null};
        check(root, 0, depth, prev);
        int counted = 0;
        LeafNode leaf = firstLeaf;
        while (leaf != null) {
            counted += leaf.size();
            leaf = leaf.next();
        }
        if (counted != size) {
            throw new ZdbException("叶子链表条目数 " + counted + " != size " + size);
        }
    }

    private void check(Node node, int level, int[] depth, LeafNode[] prev) {
        if (node.isLeaf()) {
            if (depth[0] == -1) {
                depth[0] = level;
            } else if (depth[0] != level) {
                throw new ZdbException("叶子不在同一层: " + depth[0] + " vs " + level);
            }
            if (prev[0] != null && prev[0].next() != node) {
                throw new ZdbException("叶子链表断裂");
            }
            prev[0] = (LeafNode) node;
            List<Value> keys = node.keys();
            for (int i = 1; i < keys.size(); i++) {
                if (keys.get(i - 1).compareTo(keys.get(i)) >= 0) {
                    throw new ZdbException("叶子 key 未严格递增");
                }
            }
            if (node != root && node.size() < LEAF_MIN_KEYS) {
                throw new ZdbException("叶子下溢: " + keys);
            }
            if (node.size() > MAX_KEYS) {
                throw new ZdbException("叶子上溢: " + keys);
            }
            return;
        }
        InternalNode internal = (InternalNode) node;
        List<Value> keys = internal.keys();
        for (int i = 1; i < keys.size(); i++) {
            if (keys.get(i - 1).compareTo(keys.get(i)) >= 0) {
                throw new ZdbException("内部节点 key 未严格递增");
            }
        }
        if (internal.children().size() != keys.size() + 1) {
            throw new ZdbException("内部节点孩子数不等于 key 数 + 1");
        }
        if (node != root && node.size() < INTERNAL_MIN_KEYS) {
            throw new ZdbException("内部节点下溢");
        }
        if (node.size() > MAX_KEYS) {
            throw new ZdbException("内部节点上溢");
        }
        for (int i = 0; i < internal.children().size(); i++) {
            Node child = internal.children().get(i);
            if (child.parent() != node) {
                throw new ZdbException("父指针不一致");
            }
            if (i > 0) {
                Value min = minKey(child);
                if (min.compareTo(keys.get(i - 1)) != 0) {
                    throw new ZdbException("分隔键 " + keys.get(i - 1) + " 不等于右子树最小键 " + min);
                }
            }
            check(child, level + 1, depth, prev);
        }
    }

    private Value minKey(Node node) {
        while (!node.isLeaf()) {
            node = ((InternalNode) node).children().get(0);
        }
        return ((LeafNode) node).entries().get(0).key();
    }

    /** 按层打印树结构，便于调试分裂/合并。 */
    public void print() {
        if (root == null) {
            System.out.println("<empty tree>");
            return;
        }
        Queue<Node> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            int n = queue.size();
            for (int i = 0; i < n; i++) {
                Node node = queue.poll();
                System.out.print(node.keys() + " ");
                if (!node.isLeaf()) {
                    queue.addAll(((InternalNode) node).children());
                }
            }
            System.out.println();
        }
    }
}
