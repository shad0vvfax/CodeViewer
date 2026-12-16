//! Tiny sample file to exercise the viewer's Rust support.
//!
//! Shows attributes, a struct with named fields, an enum with mixed
//! variants, an `impl` block, an `impl Trait for Type` block, a
//! free-standing function, module-level constants, and a nested
//! module.

#![allow(dead_code)]

use std::fmt;

pub const MAX_ITEMS: u32 = 100;
pub static DEFAULT_NAME: &str = "widget";

pub type Pair = (i32, i32);

#[derive(Debug, Clone)]
pub struct Widget {
    pub name: String,
    count: u32,
    items: Vec<String>,
}

impl Widget {
    pub fn new(name: String) -> Self {
        Self { name, count: 0, items: Vec::new() }
    }

    pub fn add(&mut self, item: String) -> Result<u32, &'static str> {
        if self.items.len() as u32 >= MAX_ITEMS {
            return Err("full");
        }
        self.items.push(item);
        self.count += 1;
        Ok(self.count)
    }

    pub fn items(&self) -> &[String] {
        &self.items
    }
}

impl fmt::Display for Widget {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "Widget({}: {} items)", self.name, self.count)
    }
}

pub trait Shape {
    fn area(&self) -> f64;
    fn perimeter(&self) -> f64 { 0.0 }
}

pub enum Severity {
    Info,
    Warning(u8),
    Error { code: u16, message: String },
    Critical,
}

impl Severity {
    pub fn is_fatal(&self) -> bool {
        matches!(self, Severity::Error { .. } | Severity::Critical)
    }
}

pub fn greet(name: &str) -> String {
    format!("hello, {name}")
}

pub mod inner {
    pub fn hello() -> &'static str { "hello from inner" }
}
