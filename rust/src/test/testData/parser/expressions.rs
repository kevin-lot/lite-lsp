#!/usr/bin/env run-cargo-script
fn operators(a: i32, b: i32) -> bool {
    let c = a + b * 2 - -a / 3 % 4 << 1 >> 2 & 7 | 8 ^ 9;
    let d = a as i64 <= b as i64 && !(a == b) || a != b;
    let mut e = c;
    e += 1; e -= 1; e *= 2; e /= 2; e %= 2; e &= 1; e |= 1; e ^= 1; e <<= 1; e >>= 1;
    let f = (.., a.., ..b, a..b, ..=b, a..=b);
    let g = &raw const a;
    let h = &&mut e;
    d
}

fn blocks(points: [(u8, (u8, u8)); 2]) -> Result<u8, Error> {
    if points.len() > 1 { 1 } else if points.is_empty() { 2 } else { 3 };
    match points[0].1.0 { 0 => {} 1 | 2 if true => (), 3..=9 => return Ok(1), _ => unreachable!() }
    { 1 }.to_string();
    unsafe { call() }
    let value = const { 1 + 1 };
    'outer: loop { while true { break 'outer; } continue 'outer; }
    let found = 'found: { break 'found 3; };
    for (i, p) in points.iter().enumerate() { if i == 0 { continue } }
    let Some(x) = maybe() else { return Err(Error) };
    if let Some(a) = maybe() && a > 1 && let Ok(b) = other(a) { b; }
    while let Some(top) = stack.pop() {}
    ;
    Ok(x?.y()?.z)
}

fn closures() {
    let a = |x: i32, (y, z): (i32, i32)| -> i32 { x + y + z };
    let b = move || async move { a(1, (2, 3)).await };
    let c = || || 1;
    let d = for<'a> |s: &'a str| -> &'a str { s };
    run(async || {}, |_| ());
}

fn literals() {
    let p = Point { x: 1, y, ..Default::default() };
    let q = Pair::<u8> { 0: 1, 1: 2 };
    let l = ([1, 2, 3], [0u8; 16], (1,), (), b'a', b"b", br#"c"#, c"d", cr"e", 'f', '\'', '\u{1F600}', r#"g"h"#);
    let n = (0xFF_u8, 0o17, 0b1010, 1_000, 1.5e-3, 2., 1f64, 1.max(2), tuple.0.1);
    let v = "a".parse::<Vec<Vec<u8>>>().unwrap_or_else(|_| vec![]);
    if (Point { x: 1, y: 2 }) == p {}
    let r#type = <Vec<u8> as IntoIterator>::into_iter(v);
    #[cfg(test)] let hidden = #[rustfmt::skip] [1, 2];
}
