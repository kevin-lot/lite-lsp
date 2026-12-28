fn patterns(value: Value) {
    match value {
        | A | b::C => {}
        1 | -1 | 'a'..='z' | 0.. | ..=9 | MIN..=MAX | "text" | true => {}
        ref mut name @ Some(_) => {}
        &(a, .., b) | &mut (a, b) => {}
        [first, middle @ .., last] | [] => {}
        Point { x, y: 0, ref z, .. } => {}
        Pair { 0: a, 1: _ } => {}
        Wrapper::<u8>(inner, ..) => {}
        <T as Trait>::CONST => {}
        const { 1 + 1 } => {}
        box inner => {}
        (single) => {}
        _ if let Some(x) = other => {}
    }
    let (Ok(both) | Err(both)) = result;
    for &[a, b] in pairs {}
}
