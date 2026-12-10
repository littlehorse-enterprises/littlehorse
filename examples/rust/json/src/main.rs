//! Extracts JSON paths from a JSON object variable and passes them to two tasks.
use littlehorse::{ClientConfig, Expression, Workflow, task, to_value, worker::TaskFailure};
use std::path::PathBuf;

type Error = Box<dyn std::error::Error + Send + Sync>;

fn workflow() -> Result<Workflow, Error> {
    let person =
        to_value(&serde_json::json!({"name":"Ada","car":{"brand":"Toyota","model":"Camry"}}))?;
    Ok(Workflow::define("rust-json", |wf| {
        let person = wf.declare_json_obj("person").default_value(person);
        wf.execute("rust-json-greet", person.json_path("$.name"));
        let car = wf.execute(
            "rust-json-car",
            Expression::format(
                "You drive a {0} {1}.",
                [
                    person.json_path("$.car.brand"),
                    person.json_path("$.car.model"),
                ],
            ),
        );
        wf.return_value(&car);
    })?)
}

#[task("rust-json-greet")]
async fn greet(name: String) -> Result<String, TaskFailure> {
    println!("Hello, {name}!");
    Ok(name)
}

#[task("rust-json-car")]
async fn car(description: String) -> Result<String, TaskFailure> {
    println!("{description}");
    Ok(description)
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

    greet::register(&mut client).await?;
    car::register(&mut client).await?;
    workflow()?.register(&mut client).await?;
    println!("Registered rust-json. Press Ctrl-C to stop the workers.");

    littlehorse::worker::start(config, [greet::worker(), car::worker()]).await?;
    Ok(())
}
