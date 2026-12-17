use jni::{objects::{JObject, JString}, sys::jstring, JNIEnv};
use serde_json::{json, Value};
use std::{collections::HashSet, ptr};

fn array(value: &Value) -> &[Value] {
    value.as_array().map(Vec::as_slice).unwrap_or_default()
}

fn column(row: &Value, index: usize) -> String {
    array(&row["flexColumns"][index]["musicResponsiveListItemFlexColumnRenderer"]["text"]["runs"])
        .iter()
        .filter_map(|run| run["text"].as_str())
        .collect()
}

// Android adaptation of the tab, shelf and list-row parsing in src/ytm.rs.
fn parse(response: &Value) -> Value {
    let mut seen = HashSet::new();
    let tabs = array(&response["contents"]["tabbedSearchResultsRenderer"]["tabs"]);
    let songs: Vec<_> = tabs.iter()
        .flat_map(|tab| array(&tab["tabRenderer"]["content"]["sectionListRenderer"]["contents"]))
        .flat_map(|section| array(&section["musicShelfRenderer"]["contents"]))
        .filter_map(|item| {
            let row = &item["musicResponsiveListItemRenderer"];
            let id = row["playlistItemData"]["videoId"].as_str()
                .or_else(|| row["overlay"]["musicItemThumbnailOverlayRenderer"]["content"]
                    ["musicPlayButtonRenderer"]["playNavigationEndpoint"]["watchEndpoint"]["videoId"].as_str())?;
            let title = column(row, 0);
            if title.trim().is_empty() || id.len() != 11
                || !id.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_'))
                || !seen.insert(id) {
                return None;
            }
            Some(json!({"id": id, "title": title, "subtitle": column(row, 1)}))
        })
        .take(50)
        .collect();
    json!(songs)
}

#[no_mangle]
pub extern "system" fn Java_io_github_mohdhanifali_ytmrs_RustSearch_parse(
    mut env: JNIEnv,
    _instance: JObject,
    input: JString,
) -> jstring {
    let result = (|| {
        let input: String = env.get_string(&input).ok()?.into();
        let value = serde_json::from_str::<Value>(&input).ok()?;
        if !value["contents"]["tabbedSearchResultsRenderer"]["tabs"].is_array() {
            return None;
        }
        Some(env.new_string(parse(&value).to_string()).ok()?.into_raw())
    })();
    result.unwrap_or(ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_song_rows_and_deduplicates_video_ids() {
        let row = json!({"musicResponsiveListItemRenderer": {
            "playlistItemData": {"videoId": "abcdef12345"},
            "flexColumns": [{"musicResponsiveListItemFlexColumnRenderer": {
                "text": {"runs": [{"text": "Lagu ujian"}]}
            }}]
        }});
        let response = json!({"contents": {"tabbedSearchResultsRenderer": {"tabs": [
            {"tabRenderer": {"content": {"sectionListRenderer": {"contents": [
                {"musicShelfRenderer": {"contents": [row, row]}}
            ]}}}}
        ]}}});
        assert_eq!(parse(&response), json!([{"id": "abcdef12345", "title": "Lagu ujian", "subtitle": ""}]));
        assert_eq!(parse(&json!({})), json!([]));
    }
}
