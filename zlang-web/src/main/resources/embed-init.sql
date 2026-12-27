CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);
ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return "v" + this.version + ": hello " + name; }$$;
