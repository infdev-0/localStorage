//! One error type for the whole engine; crosses the FFI boundary as a Kotlin exception.

#[derive(Debug, uniffi::Error)]
pub enum EngineError {
    Db { msg: String },
    Io { msg: String },
    Net { msg: String },
    Auth,
    Offline,
}

impl std::fmt::Display for EngineError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Db { msg } => write!(f, "db: {msg}"),
            Self::Io { msg } => write!(f, "io: {msg}"),
            Self::Net { msg } => write!(f, "net: {msg}"),
            Self::Auth => write!(f, "authentication failed"),
            Self::Offline => write!(f, "server unreachable"),
        }
    }
}
impl std::error::Error for EngineError {}

impl From<rusqlite::Error> for EngineError {
    fn from(e: rusqlite::Error) -> Self { Self::Db { msg: e.to_string() } }
}
impl From<std::io::Error> for EngineError {
    fn from(e: std::io::Error) -> Self { Self::Io { msg: e.to_string() } }
}
impl From<ureq::Error> for EngineError {
    fn from(e: ureq::Error) -> Self { Self::Net { msg: e.to_string() } }
}
pub type Res<T> = Result<T, EngineError>;
