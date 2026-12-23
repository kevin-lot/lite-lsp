// Imported from github.com/EmmyLua/IntelliJ-EmmyLua at 7f72caa2bec7 by tools/import_lua.py (Apache 2.0, see lua/THIRD_PARTY_LICENSE-emmylua.txt). Do not edit.
/*
 * Copyright (c) 2017. tangzx(love.tangzx@qq.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

@file:Suppress("RETURN_VALUE_NOT_USED")

package me.kevinlot.lite.lua.upstream

enum class LuaLanguageLevel(val version: Int) {
    LUA50(50),
    LUA51(51),
    LUA52(52),
    LUA53(53),
    LUA54(54);

    override fun toString(): String {
        return "Lua ${version / 10}.${version % 10}"
    }
}