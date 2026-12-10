//! Casts a string input to a double, then casts the double task output to an integer.
use littlehorse::{ClientConfig, LittleHorseValue, Workflow, task, worker::TaskFailure};
use std::path::PathBuf;

type Error = Box<dyn std::error::Error + Send + Sync>;

fn workflow() -> Result<Workflow, littlehorse::WorkflowError> {
    Workflow::define("rust-casting", |wf| {
        let text = wf.declare_str("string-number").with_default("3.14");
        let discounted = wf.execute("rust-casting-discount", text.cast(f64::type_definition()));
        let doubled = wf.execute(
            "rust-casting-double",
            discounted.cast(i64::type_definition()),
        );
        wf.return_value(&doubled);
    })
}

#[task("rust-casting-discount")]
async fn discount(value: f64) -> Result<f64, TaskFailure> {
    Ok(value * 0.9)
}

#[task("rust-casting-double")]
async fn double(value: i64) -> Result<i64, TaskFailure> {
    Ok(value * 2)
}

fn config() -> Result<ClientConfig, Error> {
    let path = std::env::var_os("HOME")
        .or_else(|| std::env::var_os("USERPROFILE"))
        .map(|home| PathBuf::from(home).join(".config/littlehorse.config"));
    match path.filter(|path| path.is_file()) {
        Some(path) => ClientConfig::from_file(path),
        None => ClientConfig::from_env(),
    }
}

#[tokio::main]
async fn main() -> Result<(), Error> {
    let config = config()?;
    let mut client = config.clone().connect().await?;

    discount::register(&mut client).await?;
    double::register(&mut client).await?;
    workflow()?.register(&mut client).await?;
    println!("Registered rust-casting. Press Ctrl-C to stop the workers.");

    littlehorse::worker::start(config, [discount::worker(), double::worker()]).await?;
    Ok(())
}
