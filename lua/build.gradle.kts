plugins { id("lite.grammar") }

dependencies { implementation(project(":core")) }

// src/main/grammars + src/upstream: imported from EmmyLua (see src/upstream/README.md).
liteGrammar {
    lexer("lua.flex", "me.kevinlot.lite.lua.upstream")
    parser("lua.bnf", "me.kevinlot.lite.lua.upstream.LuaParser", "me.kevinlot.lite.lua.upstream.psi")
}
