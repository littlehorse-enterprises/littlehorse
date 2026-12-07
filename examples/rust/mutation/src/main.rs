//! Assigns a task result back to a workflow variable and passes it to another task.
use littlehorse::{ClientConfig, Workflow, task, worker::TaskFailure};
use std::path::PathBuf;

type Error = Box<dyn std::error::Error + Send + Sync>;

fn workflow() -> Result<Workflow, littlehorse::WorkflowError> {
    Workflow::define("rust-mutation", |wf| {
        let name = wf.declare_str("name").with_default("Peter");
        let bitten = wf.execute("rust-spider-bite", &name);
        name.assign(&bitten);
        let news = wf.execute("rust-daily-bugle", &name);
        wf.return_value(&news);
    })
}

#[task("rust-spider-bite")]
async fn spider_bite(name: String) -> Result<String, TaskFailure> {
    Ok(if matches!(name.as_str(), "Peter" | "Miles" | "Gwen") {
        format!("{name} transforms into Spider-Man!")
    } else {
        format!("{name} remains the same.")
    })
}

#[task("rust-daily-bugle")]
async fn daily_bugle(news: String) -> Result<String, TaskFailure> {
    println!("{news}");
    Ok(news)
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

    spider_bite::register(&mut client).await?;
    daily_bugle::register(&mut client).await?;
    workflow()?.register(&mut client).await?;
    println!("Registered rust-mutation. Press Ctrl-C to stop the workers.");

    littlehorse::worker::start(config, [spider_bite::worker(), daily_bugle::worker()]).await?;
    Ok(())
}
