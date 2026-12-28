macro_rules! square { ($x:expr) => { $x * $x }; ($($x:expr),* $(,)?) => { [$($x * $x),*] }; }
macro_rules! short ( () => () );
pub macro modern($name:ident) { fn $name() {} }
macro several { ($a:tt) => {}, () => {} }

thread_local! { static CELL: Cell<u8> = const { Cell::new(0) }; }
std::arch::global_asm!("nop");
square![1, 2];

fn calls() -> Type![u8] {
    println!("{} {name}", a.b(), name = c + 1);
    assert_eq!(left.len(), 3, "message {}", x);
    let v = vec![1, 2, 3].len();
    let w = vec![0u8; 4];
    write!(f, "{}", self.x)?;
    custom!(any => tokens, @here #[at] all { } $ ~ ? 'a);
    square! { 4 }
    square! { 4 }.abs();
    match x { pattern!() => 1, _ => matches!(y, Some(1..=3) | None if true) }
}
