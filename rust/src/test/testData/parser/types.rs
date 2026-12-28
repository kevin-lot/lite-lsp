type A = (u8, (u8,), (), [u8], [u8; 2 * SIZE], !, _);
type B<'a> = &'a mut dyn Fn(&str, u8) -> Box<dyn FnMut()>;
type C = for<'a> unsafe extern "C" fn(name: &'a str, u8, ...) -> *mut u8;
type D = <Vec<u8> as IntoIterator>::Item;
type E = Map<String, Vec<Vec<Option<u8>>>>;
type F = Array<u8, 3, { 1 + 2 }, -1, 'x', true>;
type G = Box<dyn for<'a> Fn(&'a str) -> &'a str + Send + 'static>;
type H = impl Iterator<Item = u8, IntoIter: Clone> + ?Sized;
type I = *const (dyn Send + Sync);
type J = ::std::vec::Vec::<u8>;
type K = &'static &&str;
type L = dyn::Name;
type M = Box<dyn>;
fn shifts<T: Into<Vec<Vec<u8>>>>(a: T) -> Vec<Vec<u8>> where Vec<Vec<u8>>: From<T>, 'static: 'static {}
