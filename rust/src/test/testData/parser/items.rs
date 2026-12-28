#![allow(dead_code)]
//! The documentation of the file.
extern crate alloc;
extern crate self as me;
use std::{self, collections::{BTreeMap as Map, HashMap}, io::*};
use ::core::fmt::Write as _;
use {crate::a, super::b};
pub(crate) use self::c::d;

/// A struct.
#[derive(Debug, Clone)]
pub struct Point<T = i32, const N: usize = 3> where T: Copy { pub x: T, pub(in crate::a) y: [T; N], }
struct Unit;
pub(super) struct Pair<T>(pub T, #[serde(skip)] T) where T: Clone;
union Bits { int: u32, float: f32 }
enum Shape { Empty, Circle(f64), Rect { w: f64, h: f64 }, #[default] Other = 1 << 4 }

pub static mut COUNT: usize = 0;
const _: () = assert!(true);
type Alias<'a, T> = Result<&'a T, Box<dyn Error + 'a>>;

unsafe extern "C" { fn puts(s: *const c_char, ...) -> c_int; static environ: *const u8; type Opaque; }
extern { fn abort() -> !; }

mod outside;
pub mod inside { #![allow(unused)] fn f() {} }

pub unsafe auto trait Marker {}
trait Animal: Send + 'static where Self: Sized {
    const LEGS: u8 = 4;
    type Food<'a>: Eat + ?Sized where Self: 'a;
    fn name(&self) -> String;
    fn eat(self: Box<Self>, #[allow(unused)] food: Self::Food<'_>) {}
    make_methods!(a, b);
}
trait Both = Clone + Send;

impl<T: Copy> Point<T> { pub const fn new(x: T) -> Self { Self { x, y: [x; 3] } } }
unsafe impl<'a, T> Send for &'a Pair<T> {}
impl !Sync for Unit {}
impl<T> Animal for Unit { type Food<'a> = &'a T; default fn name(&self) -> String { String::new() } }

pub async fn load<'a, 'b: 'a, F>(mut self_: &'a str, f: F) -> impl Future<Output = u8> + 'a where F: Fn(&str) -> u8, for<'c> &'c F: Send { f(self_) }
const unsafe extern "C" fn raw(&mut self) {}
fn by_reference<'a>(&'a mut self, _: ()) {}
