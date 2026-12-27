-- Z + SQL 统一交互会话：同一终端混输，共享同一对象堆
CREATE CLASS Counter (value int DEFAULT 10, step int DEFAULT 2);
ALTER CLASS Counter ADD METHOD inc AS "public int inc() { this.value = this.value + this.step; return this.value; }";
int x = 10;
x + 5;
Counter c = new Counter(x, 3);
SELECT OID, value, step FROM Counter;
@1.inc();
INSERT INTO Counter (value, step) VALUES (5, 4) RETURN OID;
@2.inc();
SELECT OID, value, step FROM Counter;
EXIT;
