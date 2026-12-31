package me.kevinlot.lite.dart

import me.kevinlot.lite.core.annotated
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers (comments, rainbow brackets). */
@RunWith(JUnit4::class)
class DartHighlightingTest : DartTestCase() {
    /**
     * Without resolve: a name written like a type is one (a constructor call, a static access); a member after a dot is
     * a field.
     */
    @Test
    fun `a widget is colored by kind`() {
        assertEquals(
            "import:KEYWORD as:KEYWORD Mode:CLASS off:CONSTANT on:CONSTANT Badge:CLASS T:CLASS StatelessWidget:TYPE "
            + "static:KEYWORD int:TYPE max:FIELD String:TYPE label:FIELD Badge:FUNCTION_DECL required:KEYWORD "
            + "String:TYPE "
            + "get:KEYWORD title:FUNCTION_DECL toUpperCase:FUNCTION_CALL @:ANNOTATION override:ANNOTATION Widget:TYPE "
            + "build:FUNCTION_DECL BuildContext:TYPE context:PARAMETER Padding:TYPE padding:PARAMETER EdgeInsets:TYPE "
            + "all:FUNCTION_CALL child:PARAMETER Text:TYPE style:PARAMETER TextStyle:TYPE color:PARAMETER Colors:TYPE "
            + "blue:FIELD _BadgeState:CLASS main:FUNCTION_DECL Badge:TYPE int:TYPE label:PARAMETER "
            + "print:FUNCTION_CALL "
            + "title:FIELD length:FIELD Mode:TYPE on:FIELD runApp:FUNCTION_CALL MaterialApp:TYPE home:PARAMETER "
            + "size:PARAMETER",
            annotated(
                """
                import 'package:flutter/material.dart' as m;
                enum Mode { off, on }
                class Badge<T> extends StatelessWidget {
                  static const int max = 3;
                  final String label;
                  const Badge({super.key, required this.label});
                  String get title => label.toUpperCase();
                  @override
                  Widget build(BuildContext context) => Padding(
                    padding: const EdgeInsets.all(8),
                    child: Text(title, style: TextStyle(color: Colors.blue)),
                  );
                }
                class _BadgeState {}
                void main() {
                  final b = Badge<int>(label: 'x');
                  print(b.title.length);
                  var mode = Mode.on;
                  const MAX_SIZE = 2;
                  runApp(m.MaterialApp(home: b, size: MAX_SIZE));
                }
                """
                    .trimIndent(),
            ),
        )
    }

    @Test
    fun `annotator colors`() {
        myFixture.configureByText(
            "a.dart",
            "class A { int n = 0; void m(int p) { g(p); } }\nvoid g(int v) {}\n@override A make({A? other}) => A();",
        )
        val keys = myFixture
            .doHighlighting()
            .mapNotNull { it.forcedTextAttributesKey }
            .toSet()
        assertTrue(
            keys.toString(),
            keys.containsAll(listOf(
                DartColors.CLASS,
                DartColors.FIELD,
                DartColors.FUNCTION_DECL,
                DartColors.PARAMETER,
                DartColors.FUNCTION_CALL,
                DartColors.TYPE,
            )),
        )
    }

    private fun annotated(code: String): String {
        return myFixture.annotated("a.dart", code, "DART_")
    }
}
