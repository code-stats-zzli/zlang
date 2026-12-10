package z.db.index;

import z.db.common.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static z.db.testutil.TestUtil.check;
import static z.db.testutil.TestUtil.eq;
import static z.db.testutil.TestUtil.run;

/** B+ 树测试：大批量插入/范围扫描/删除 + 小规模逐步校验分裂与合并。 */
public final class BPlusTreeTest {
    public static void main(String[] args) {
        run("插入 1 万随机 key 后中序遍历有序", () -> {
            BPlusTree tree = new BPlusTree();
            List<Integer> keys = shuffled(10000, 7L);
            for (int i = 0; i < keys.size(); i++) {
                tree.insert(Value.ofInt(keys.get(i)), "v" + keys.get(i));
                if (i % 500 == 0) {
                    tree.validate();
                }
            }
            tree.validate();
            eq(10000, tree.size(), "size");
            List<Object> all = tree.scan();
            eq(10000, all.size(), "全扫描条数");
            for (int i = 0; i < 10000; i++) {
                eq("v" + i, all.get(i), "第 " + i + " 条应有序");
            }
        });

        run("随机查找全部命中", () -> {
            BPlusTree tree = new BPlusTree();
            for (int i = 0; i < 2000; i++) {
                tree.insert(Value.ofInt(i), i * 2);
            }
            for (int i = 0; i < 2000; i++) {
                eq(i * 2, tree.search(Value.ofInt(i)), "key " + i);
            }
            eq(null, tree.search(Value.ofInt(9999)), "不存在的 key");
        });

        run("范围扫描边界为闭区间", () -> {
            BPlusTree tree = new BPlusTree();
            for (int i = 0; i < 500; i++) {
                tree.insert(Value.ofInt(i), i);
            }
            List<Object> range = tree.rangeScan(Value.ofInt(100), Value.ofInt(200));
            eq(101, range.size(), "闭区间条数");
            eq(100, range.get(0), "下界包含");
            eq(200, range.get(range.size() - 1), "上界包含");
            eq(500, tree.rangeScan(null, null).size(), "无界扫描");
            eq(0, tree.rangeScan(Value.ofInt(600), null).size(), "空区间");
        });

        run("覆盖相同 key 不增加 size", () -> {
            BPlusTree tree = new BPlusTree();
            tree.insert(Value.ofInt(5), "old");
            tree.insert(Value.ofInt(5), "new");
            eq(1, tree.size(), "size 不变");
            eq("new", tree.search(Value.ofInt(5)), "值被覆盖");
        });

        run("小数据集逐步分裂/合并后结构合法", () -> {
            BPlusTree tree = new BPlusTree();
            for (int i = 1; i <= 20; i++) {
                tree.insert(Value.ofInt(i), i);
                tree.validate();
            }
            List<Integer> order = new ArrayList<>();
            for (int i = 1; i <= 20; i++) {
                order.add(i);
            }
            Collections.shuffle(order, new java.util.Random(11L));
            for (int i = 0; i < order.size(); i++) {
                check(tree.delete(Value.ofInt(order.get(i))), "应删除 key " + order.get(i));
                eq(null, tree.search(Value.ofInt(order.get(i))), "删除后查不到");
                tree.validate();
            }
            eq(0, tree.size(), "全部删除");
            check(tree.scan().isEmpty(), "空树扫描");
        });

        run("删除 1 万随机 key 后结构合法", () -> {
            BPlusTree tree = new BPlusTree();
            List<Integer> keys = shuffled(10000, 99L);
            for (int key : keys) {
                tree.insert(Value.ofInt(key), key);
            }
            List<Integer> deleteOrder = shuffled(10000, 123L);
            for (int i = 0; i < deleteOrder.size(); i++) {
                tree.delete(Value.ofInt(deleteOrder.get(i)));
                if (i % 500 == 0) {
                    tree.validate();
                }
            }
            tree.validate();
            eq(0, tree.size(), "删除后 size");
        });
    }

    private static List<Integer> shuffled(int count, long seed) {
        List<Integer> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(i);
        }
        Collections.shuffle(list, new Random(seed));
        return list;
    }
}
