use serde::{Deserialize, Serialize};

#[derive(Serialize, Deserialize, Clone, Copy, PartialEq, Eq, Debug)]
#[serde(rename_all = "lowercase")]
pub enum Stream {
    Thought,
    Agent,
    Call,
    Output,
}

#[derive(Serialize, Deserialize, Clone, PartialEq, Eq, Debug)]
pub struct Live {
    pub kind: Stream,
    pub id: String,
    pub name: String,
    pub text: String,
}
