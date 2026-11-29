// Imported from github.com/JetBrains/kotlin at a0a36214272d by tools/import_kotlin.py (Apache 2.0, see kotlin/THIRD_PARTY_LICENSE-kotlin.txt). Do not edit.
/*
 * Copyright 2010-2015 JetBrains s.r.o.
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

package me.kevinlot.lite.kotlin.upstream.lexer;

import com.intellij.psi.tree.IElementType;
import kotlin.DeprecationLevel;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;
import me.kevinlot.lite.kotlin.KtLanguage;

public class KtToken extends IElementType {
    private static final int INVALID_ID = -1;

    public final int tokenId;

    @kotlin.Deprecated(
            message = "Use the 'KtToken(String, int)' constructor instead",
            level = DeprecationLevel.HIDDEN
    )
    @Deprecated
    public KtToken(@NotNull @NonNls String debugName) {
        this(debugName, INVALID_ID);
    }

    public KtToken(@NotNull @NonNls String debugName, int tokenId) {
        super(debugName, KtLanguage.INSTANCE);
        this.tokenId = tokenId;
    }
}
