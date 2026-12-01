// Reference service of the ephemeral database fixture: minimal API + EF Core on SQLite held in memory.
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;

var builder = WebApplication.CreateBuilder(args);

// The open connection owns the in-memory database: it must live as long as the process, or the data disappears.
using var connection = new SqliteConnection("Data Source=:memory:");
connection.Open();
builder.Services.AddDbContext<ShopContext>(options => options.UseSqlite(connection));

var app = builder.Build();

// Schema and seed are created before the server starts listening, so a 200 on /health means the database is ready.
using (var scope = app.Services.CreateScope())
{
    SeedData.Apply(scope.ServiceProvider.GetRequiredService<ShopContext>());
}

app.MapGet("/health", async (ShopContext db) =>
{
    await db.Products.CountAsync();
    return Results.Ok(new { status = "UP" });
});

app.MapGet("/api/products", async (ShopContext db) => await db.Products.OrderBy(p => p.Id).ToListAsync());

app.MapGet("/api/products/{id:int}", async (int id, ShopContext db) =>
    await db.Products.FindAsync(id) is { } product ? Results.Ok(product) : Results.NotFound());

app.MapPost("/api/products", async (NewProduct input, ShopContext db) =>
{
    var product = new Product { Name = input.Name, Stock = input.Stock };
    db.Products.Add(product);
    await db.SaveChangesAsync();
    return Results.Created($"/api/products/{product.Id}", product);
});

app.MapPost("/api/products/{id:int}/restock", async (int id, int units, ShopContext db) =>
{
    var product = await db.Products.FindAsync(id);
    if (product is null)
    {
        return Results.NotFound();
    }
    product.Stock += units;
    await db.SaveChangesAsync();
    return Results.Ok(product);
});

app.MapDelete("/api/products/{id:int}", async (int id, ShopContext db) =>
{
    var product = await db.Products.FindAsync(id);
    if (product is null)
    {
        return Results.NotFound();
    }
    db.Products.Remove(product);
    await db.SaveChangesAsync();
    return Results.NoContent();
});

app.Run();

record NewProduct(string Name, int Stock);

class Product
{
    public int Id { get; set; }
    public string Name { get; set; } = "";
    public int Stock { get; set; }
}

class ShopContext(DbContextOptions<ShopContext> options) : DbContext(options)
{
    public DbSet<Product> Products => Set<Product>();
}

static class SeedData
{
    // Fixed ids and values: every start of the service begins from exactly this catalog.
    public static void Apply(ShopContext db)
    {
        db.Database.EnsureCreated();
        db.Products.AddRange(
            new Product { Id = 1, Name = "Keyboard", Stock = 10 },
            new Product { Id = 2, Name = "Mouse", Stock = 25 },
            new Product { Id = 3, Name = "Monitor", Stock = 5 });
        db.SaveChanges();
    }
}
