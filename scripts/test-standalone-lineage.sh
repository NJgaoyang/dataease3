#!/usr/bin/env bash
# Compile the dependency-free lineage classes with JDK 21 only; no Maven,
# npm, database, downloads or remote workflows.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
command -v javac >/dev/null || { echo "JDK 21 is required" >&2; exit 1; }
command -v java >/dev/null || { echo "JDK 21 is required" >&2; exit 1; }
TMP="$(mktemp -d)"
trap 'rm -rf -- "$TMP"' EXIT
SRC="$ROOT/core/core-backend/src/main/java/io/dataease/enterprise/service"
cat > "$TMP/SqlTemplateSmoke.java" <<'EOF'
package io.dataease.enterprise.service;
public class SqlTemplateSmoke {
    public static void main(String[] args) {
        String p="select id from t where ";
        expect(p+"$DE_PARAM{name like '%$[name]%'}",p+"(name like ?)");
        expect(p+"$DE_PARAM{(id=$[id]) AND (amount between $[lo] and $[hi])}",p+"((id = ?) AND (amount between ? AND ?))");
        expect(p+"$DE_PARAM{id in ($f2cde[12])}",p+"(id in (?))");
        expect(p+"id=${id}",p+"id=?");
        reject(p+"$DE_PARAM{name like '%$[name]%' OR 1=1}");
        reject("select id from t_${suffix}");
        reject(p+"$DE_PARAM{(id=$[id]) OR (id in (select id from private_table))}");
        reject(p+"id=${id}x");
        System.out.println("8 independent SQL template smoke checks passed");
    }
    static void expect(String input,String expected) {
        String actual=LineageSqlTemplate.normalize(input);
        if(!actual.equals(expected))throw new AssertionError(actual+" != "+expected);
    }
    static void reject(String input) {
        try{LineageSqlTemplate.normalize(input);throw new AssertionError("Unexpectedly accepted template");}
        catch(IllegalArgumentException expected){}
    }
}
EOF
javac -encoding UTF-8 --release 21 -d "$TMP/classes" \
  "$SRC/LineageSqlTemplate.java" "$TMP/SqlTemplateSmoke.java"
java -cp "$TMP/classes" io.dataease.enterprise.service.SqlTemplateSmoke
echo "Standalone resource lineage smoke checks completed; full SQL parser, Spring, database and browser tests remain separate."
