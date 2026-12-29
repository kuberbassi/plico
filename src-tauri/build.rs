use std::{env, fs, path::PathBuf};

fn main() {
    let env_file = PathBuf::from(env::var_os("CARGO_MANIFEST_DIR").unwrap()).join("../.env");
    println!("cargo:rerun-if-changed={}", env_file.display());
    let local = fs::read_to_string(&env_file).unwrap_or_default();
    for name in ["PLICO_GOOGLE_CLIENT_ID", "PLICO_GOOGLE_CLIENT_SECRET"] {
        println!("cargo:rerun-if-env-changed={name}");
        let configured = env::var(name).ok().or_else(|| {
            local.lines().find_map(|line| {
                let (key, value) = line.trim().split_once('=')?;
                (key.trim() == name).then(|| value.trim().trim_matches(['\'', '"']).to_owned())
            })
        });
        if let Some(value) =
            configured.filter(|value| !value.is_empty() && !value.contains(['\r', '\n']))
        {
            println!("cargo:rustc-env={name}={value}");
        }
    }
    tauri_build::build()
}
