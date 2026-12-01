// Minimal reference service of the web grading fixture: readiness plus one computed endpoint.
var builder = WebApplication.CreateBuilder(args);
var app = builder.Build();

app.MapGet("/health", () => Results.Ok(new { status = "UP" }));
app.MapGet("/api/sum", (int a, int b) => Results.Ok(new { sum = Add(a, b) }));

app.Run();

static int Add(int left, int right) => left + right;
