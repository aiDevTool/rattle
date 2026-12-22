package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.hints.RattleChainHintsProvider
import ai.dev.tools.rattle.ide.hints.RattleParameterHintsProvider
import ai.dev.tools.rattle.ide.hints.RattleTypeHintsProvider
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider
import com.intellij.testFramework.utils.inlays.declarative.DeclarativeInlayHintsProviderTestCase

/** The hints in the code. A test's text has each one where the editor shows it, as `/*<# text #>*/`. */
class RattleInlayHintsTest : DeclarativeInlayHintsProviderTestCase() {
    private fun check(provider: InlayHintsProvider, text: String) = doTestProvider("lib.rt", text.trimIndent(), provider)

    private fun types(text: String) = check(RattleTypeHintsProvider(), text)

    private fun parameters(text: String) = check(RattleParameterHintsProvider(), text)

    private fun chains(text: String) = check(RattleChainHintsProvider(), text)

    // Types

    fun `test a variable's type`() = types(
        """
        struct Point { x: u8 }
        fn make() -> Point { loop {} }
        fn f(a: u8) {
            let p/*<# : Point #>*/ = make();
            let x/*<# : u8 #>*/ = p.x;
            let both/*<# : (u8, bool) #>*/ = (a, a < 2);
        }
        """,
    )

    fun `test a number with no suffix, by what its variable is used for`() = types(
        """
        fn take(a: u8) {}
        fn f(n: usize) -> u16 {
            let mut i/*<# : usize #>*/ = 0;
            while i < n { i += 1; }
            let small/*<# : u8 #>*/ = 1;
            take(small);
            let open = 2;
            let back/*<# : u16 #>*/ = 3;
            back
        }
        """,
    )

    fun `test no hint where the type is written or plain`() = types(
        """
        struct Point { x: u8 }
        impl Point { fn new() -> Point { loop {} } }
        fn f(a: u8) {
            let n: u8 = a;
            let one = 1;
            let text = "a";
            let p = Point { x: 1 };
            let q = Point::new();
            let wide = a as u32;
            let _unused = a;
            let unknown = missing();
        }
        """,
    )

    fun `test a generic call gets a hint and a constructor none`() = types(
        """
        struct Wrap<T>(T);
        impl<T> Wrap<T> { fn new(value: T) -> Wrap<T> { loop {} } }
        fn wrap<T>(value: T) -> Wrap<T> { loop {} }
        fn f(a: u8) {
            let w/*<# : Wrap<u8> #>*/ = wrap(a);
            let v = Wrap::new(a);
        }
        """,
    )

    fun `test the variables of patterns and loops`() = types(
        """
        enum Option<T> { None, Some(T) }
        fn f(o: Option<u8>, pair: (bool, char), all: &[u16]) {
            let (yes/*<# : bool #>*/, letter/*<# : char #>*/) = pair;
            if let Option::Some(n/*<# : u8 #>*/) = o {}
            for item/*<# : &u16 #>*/ in all {}
            match o { Option::Some(m/*<# : u8 #>*/) => {}, Option::None => {} }
        }
        """,
    )

    fun `test a closure's parameters`() = types(
        """
        trait Fn<A> { type Output; }
        fn each<F: Fn(u8, bool)>(f: F) {}
        fn f() {
            each(|a/*<# : u8 #>*/, b/*<# : bool #>*/| {});
            each(|a: u8, _| {});
        }
        """,
    )

    // Parameters

    fun `test the names of parameters`() = parameters(
        """
        fn resize(width: u8, height: u8) {}
        fn f(n: u8) {
            resize(/*<# width: #>*/1, /*<# height: #>*/n + 1);
        }
        """,
    )

    fun `test no name where the argument says it`() = parameters(
        """
        struct Size { width: u8 }
        fn resize(width: u8, height: u8, _depth: u8) {}
        fn f(width: u8, size: Size, new_height: u8) {
            resize(width, new_height, 1);
            resize(size.width, /*<# height: #>*/2, 1);
            resize(&width, /*<# height: #>*/2, 1);
        }
        """,
    )

    fun `test a method's parameters`() = parameters(
        """
        struct Canvas;
        impl Canvas { fn line(&self, from: u8, to: u8) {} fn set_top(&self, top: u8) {} }
        fn f(c: Canvas) {
            c.line(/*<# from: #>*/1, /*<# to: #>*/2);
            Canvas::line(&c, /*<# from: #>*/1, /*<# to: #>*/2);
            c.set_top(3);
        }
        """,
    )

    fun `test no name for a constructor or an unknown function`() = parameters(
        """
        struct Pair(u8, u8);
        fn f() {
            Pair(1, 2);
            missing(1, 2);
        }
        """,
    )

    // Chains

    fun `test a chain over several lines`() = chains(
        """
        struct Words;
        struct Letters;
        struct Count;
        impl Words { fn letters(&self) -> Letters { loop {} } }
        impl Letters { fn count(&self) -> Count { loop {} } }
        impl Count { fn get(&self) -> u8 { 0 } }
        fn f(words: Words) {
            let n = words/*<# Words #>*/
                .letters()/*<# Letters #>*/
                .count()/*<# Count #>*/
                .get();
        }
        """,
    )

    fun `test no hint for a short chain`() = chains(
        """
        struct Words;
        struct Letters;
        impl Words { fn letters(&self) -> Letters { loop {} } }
        impl Letters { fn count(&self) -> u8 { 0 } }
        fn f(words: Words) {
            let n = words.letters().count();
            let m = words
                .letters().count();
        }
        """,
    )
}
