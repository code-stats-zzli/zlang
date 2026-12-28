package z.lang;

import org.junit.jupiter.api.Test;
import z.lang.ast.Ast;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 纯 AST 类持有结构树：字段持有主边、方法实现附加边、环与深度边界。 */
class AstHoldingTreeTest {

    private static final String SOURCE = ""
            + "public class OrderService {\n"
            + "  private OrderRepository repo;\n"
            + "  private PricingEngine pricing;\n"
            + "  public OrderItem submit(int qty) {\n"
            + "    OrderItem item = new OrderItem();\n"
            + "    this.repo.save(item);\n"
            + "    return item;\n"
            + "  }\n"
            + "}\n"
            + "public class OrderRepository {\n"
            + "  private OrderStore store;\n"
            + "  public void save(OrderItem item) { this.store.put(item); }\n"
            + "}\n"
            + "public class OrderStore {\n"
            + "  private OrderItem[] items;\n"
            + "  public void put(OrderItem item) { }\n"
            + "}\n"
            + "public class OrderItem {\n"
            + "  private Money price;\n"
            + "  private String sku;\n"
            + "}\n"
            + "public class Money {\n"
            + "  private long cents;\n"
            + "}\n"
            + "public class PricingEngine { }\n"
            + "public static void main() { }\n";

    @Test
    void fieldHoldingIsPrimaryAndRecursive() {
        List<Ast.ClassDecl> classes = Parser.parse(SOURCE).classes;
        Map<String, Object> tree = AstHoldingTree.build("OrderService", classes, new AstHoldingTree.Options());

        assertEquals("OrderService", tree.get("class"));
        assertEquals(0, tree.get("depth"));
        List<?> fields = (List<?>) tree.get("fields");
        assertEquals(2, fields.size());
        assertEquals("field", child(tree, "OrderRepository").get("via"));
        assertEquals("repo", child(tree, "OrderRepository").get("label"));

        Map<String, Object> repo = (Map<String, Object>) child(tree, "OrderRepository").get("node");
        assertEquals("OrderRepository", repo.get("class"));
        assertEquals(1, repo.get("depth"));
        Map<String, Object> store = (Map<String, Object>) child(repo, "OrderStore").get("node");
        Map<String, Object> item = (Map<String, Object>) child(store, "OrderItem").get("node");
        assertEquals("Money", child(item, "Money").get("type"));
        assertNotNull(child(item, "String"), "String 字段应产生持有边");
        assertTrue(((Map<?, ?>) child(item, "String")).get("builtin").equals(Boolean.TRUE));
        assertFalse(tree.containsKey("methods"), "默认不展开方法实现");
    }

    @Test
    void methodImplementationAddsNewAndCallEdges() {
        List<Ast.ClassDecl> classes = Parser.parse(SOURCE).classes;
        AstHoldingTree.Options opt = new AstHoldingTree.Options();
        opt.includeMethods = true;
        Map<String, Object> tree = AstHoldingTree.build("OrderService", classes, opt);

        assertTrue(tree.containsKey("methods"));
        Map<String, Object> newItem = findEdge(tree, "new", "OrderItem");
        assertNotNull(newItem, "方法体 new OrderItem() 应产生 new 边");
        assertEquals("submit", newItem.get("method"));
        Map<String, Object> callRepo = findEdge(tree, "call", "OrderRepository");
        assertNotNull(callRepo, "this.repo.save() 应解析为字段类型调用边");
        assertEquals("submit:repo()", callRepo.get("label"));
        Map<String, Object> localItem = findEdge(tree, "local", "OrderItem");
        assertNotNull(localItem, "局部变量 OrderItem item 应产生 local 边");
    }

    @Test
    void cycleAndDepthAreBounded() {
        String src = "public class A { private B b; }\n"
                + "public class B { private A a; private C c; }\n"
                + "public class C { private int n; }\n"
                + "public static void main() { }\n";
        List<Ast.ClassDecl> classes = Parser.parse(src).classes;
        AstHoldingTree.Options opt = new AstHoldingTree.Options();
        opt.maxDepth = 2;
        Map<String, Object> tree = AstHoldingTree.build("A", classes, opt);

        Map<String, Object> b = (Map<String, Object>) child(tree, "B").get("node");
        Map<String, Object> aEdge = child(b, "A");
        assertTrue((Boolean) aEdge.get("cycle"), "A→B→A 应标记环且停止展开");
        assertNull(aEdge.get("node"));
        Map<String, Object> cEdge = child(b, "C");
        assertTrue((Boolean) cEdge.get("truncated"), "超过 maxDepth 应标记截断");
        assertNull(cEdge.get("node"));
    }

    @Test
    void referenceTypesCoverArraysGenericsAndWildcards() {
        ZType t = ZType.generic("Box", List.of(
                ZType.array(ZType.ref("Item")),
                ZType.wildcard(ZType.ref("Price"), null)));
        assertEquals(List.of("Box", "Item", "Price"), AstHoldingTree.referenceTypes(t));
    }

    @Test
    void unknownRootIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> AstHoldingTree.build("Missing", Parser.parse(SOURCE).classes, null));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> child(Map<String, Object> node, String type) {
        for (Object o : (List<?>) node.get("children")) {
            Map<String, Object> e = (Map<String, Object>) o;
            if (type.equals(e.get("type"))) return e;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findEdge(Map<String, Object> node, String via, String type) {
        for (Object o : (List<?>) node.get("children")) {
            Map<String, Object> e = (Map<String, Object>) o;
            if (via.equals(e.get("via")) && type.equals(e.get("type"))) return e;
            if (e.get("node") != null) {
                Map<String, Object> found = findEdge((Map<String, Object>) e.get("node"), via, type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
