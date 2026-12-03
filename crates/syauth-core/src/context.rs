//! Authentication context carried in the signed challenge payload.
//!
//! PAM describes the request (service, user, terminal, command) in the
//! challenge payload. The phone displays it before the biometric prompt and
//! signs `version || nonce || payload`, so PAM can check that the user
//! approved exactly the request PAM issued.
//!
//! Encoding: UTF-8 lines, the first being [`CONTEXT_MAGIC`], followed by
//! `key=value` lines. Values never contain control or bidirectional
//! formatting characters.

/// First line of every context payload.
pub const CONTEXT_MAGIC: &str = "syauth-ctx/1";

/// Maximum encoded payload length. Keeps the challenge frame (33 bytes of
/// header and tag plus payload) within one notification at a 247-byte ATT
/// MTU.
pub const MAX_CONTEXT_LEN: usize = 200;

/// Maximum bytes kept for the service, user, and terminal fields.
const SHORT_FIELD_MAX: usize = 32;

/// Marker appended to a shortened value.
const ELLIPSIS: &str = "…";

/// What a PAM conversation asks the phone to approve.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct AuthContext {
    /// PAM service name, e.g. `sudo`.
    pub service: String,
    /// User being authenticated.
    pub user: String,
    /// Terminal or display, if known.
    pub tty: String,
    /// Command line of the requesting process.
    pub command: String,
}

impl AuthContext {
    /// Render an argument vector as one shell-quoted command line.
    #[must_use]
    pub fn command_from_argv<S: AsRef<str>>(argv: &[S]) -> String {
        argv.iter().map(|a| shell_quote(a.as_ref())).collect::<Vec<_>>().join(" ")
    }

    /// Encode as a payload of at most [`MAX_CONTEXT_LEN`] bytes. The
    /// command receives whatever space the other fields leave.
    #[must_use]
    pub fn encode(&self) -> Vec<u8> {
        let mut out = String::from(CONTEXT_MAGIC);
        for (key, value) in [("service", &self.service), ("user", &self.user), ("tty", &self.tty)] {
            out.push_str(&format!("\n{key}={}", truncate(&sanitize(value), SHORT_FIELD_MAX)));
        }
        out.push_str("\ncommand=");
        let budget = MAX_CONTEXT_LEN.saturating_sub(out.len());
        out.push_str(&truncate(&sanitize(&self.command), budget));
        out.into_bytes()
    }
}

fn shell_quote(arg: &str) -> String {
    let safe = !arg.is_empty() && arg.chars().all(|c| c.is_ascii_alphanumeric() || "_@%+=:,./-".contains(c));
    if safe {
        arg.to_owned()
    } else {
        format!("'{}'", arg.replace('\'', r"'\''"))
    }
}

/// Replace characters that could hide or reorder displayed text.
fn sanitize(value: &str) -> String {
    value
        .chars()
        .map(|c| {
            let bidi = matches!(
                c,
                '\u{061c}' | '\u{200e}' | '\u{200f}' | '\u{202a}'..='\u{202e}' | '\u{2066}'..='\u{2069}'
            );
            if c.is_control() || bidi { '?' } else { c }
        })
        .collect()
}

/// Shorten `value` to at most `max` bytes on a character boundary, marking
/// any cut with [`ELLIPSIS`].
fn truncate(value: &str, max: usize) -> String {
    if value.len() <= max {
        return value.to_owned();
    }
    let mut end = max.saturating_sub(ELLIPSIS.len());
    while !value.is_char_boundary(end) {
        end -= 1;
    }
    format!("{}{ELLIPSIS}", &value[..end])
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ctx(command: &str) -> AuthContext {
        AuthContext {
            service: "sudo".into(),
            user: "alice".into(),
            tty: "/dev/pts/3".into(),
            command: command.into(),
        }
    }

    #[test]
    fn encodes_fields_in_order() {
        let text = String::from_utf8(ctx("sudo pacman -Syu").encode()).expect("utf8");
        assert_eq!(
            text,
            "syauth-ctx/1\nservice=sudo\nuser=alice\ntty=/dev/pts/3\ncommand=sudo pacman -Syu"
        );
    }

    #[test]
    fn quotes_ambiguous_arguments() {
        let command = AuthContext::command_from_argv(&["sudo", "rm", "a b", "", "it's"]);
        assert_eq!(command, r"sudo rm 'a b' '' 'it'\''s'");
    }

    #[test]
    fn neutralizes_control_and_bidi_characters() {
        let text = String::from_utf8(ctx("rm\nservice=fake \u{202e}txt.exe \u{061c}-1").encode()).expect("utf8");
        assert_eq!(text.lines().count(), 5);
        assert!(text.ends_with("command=rm?service=fake ?txt.exe ?-1"), "{text}");
    }

    #[test]
    fn caps_length_and_marks_truncation() {
        let long = "é".repeat(400);
        let payload = ctx(&long).encode();
        assert!(payload.len() <= MAX_CONTEXT_LEN);
        let text = String::from_utf8(payload).expect("truncation keeps utf8");
        assert!(text.ends_with(ELLIPSIS));

        let mut wide = ctx("ls");
        wide.user = "u".repeat(100);
        let text = String::from_utf8(wide.encode()).expect("utf8");
        assert!(text.contains(&format!("user={}{ELLIPSIS}\n", "u".repeat(SHORT_FIELD_MAX - ELLIPSIS.len()))));
    }
}
