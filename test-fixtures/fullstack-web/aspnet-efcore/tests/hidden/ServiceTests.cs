using System.Net;
using System.Net.Http.Json;
using System.Text.Json;
using Microsoft.VisualStudio.TestTools.UnitTesting;

[assembly: DoNotParallelize]

namespace Exercise.Hidden;

/// <summary>Hidden HTTP tests: they only talk to the service at TPI_BASE_URL and leave the data as they found it.</summary>
[TestClass]
public sealed class ServiceTests
{
    private static readonly HttpClient Client = new()
    {
        BaseAddress = new Uri(Environment.GetEnvironmentVariable("TPI_BASE_URL")
            ?? throw new InvalidOperationException("TPI_BASE_URL is not set")),
        Timeout = TimeSpan.FromSeconds(10),
    };

    [TestMethod]
    public async Task HealthAnswersOk()
    {
        using var response = await Client.GetAsync("/health");
        Assert.AreEqual(HttpStatusCode.OK, response.StatusCode);
    }

    [TestMethod]
    public async Task CatalogStartsFromTheDocumentedSeed()
    {
        var products = await Client.GetFromJsonAsync<JsonElement>("/api/products");
        var rows = products.EnumerateArray()
            .Select(p => $"{p.GetProperty("id").GetInt32()}:{p.GetProperty("name").GetString()}:{p.GetProperty("stock").GetInt32()}");
        CollectionAssert.AreEqual(new[] { "1:Keyboard:10", "2:Mouse:25", "3:Monitor:5" }, rows.ToArray());
    }

    [TestMethod]
    public async Task ProductByIdReturnsTheSeededRow()
    {
        var product = await Client.GetFromJsonAsync<JsonElement>("/api/products/2");
        Assert.AreEqual("Mouse", product.GetProperty("name").GetString());
        Assert.AreEqual(25, product.GetProperty("stock").GetInt32());
    }

    [TestMethod]
    public async Task CreatedProductCanBeReadBack()
    {
        var id = await Create("Webcam", 7);
        try
        {
            var product = await Client.GetFromJsonAsync<JsonElement>($"/api/products/{id}");
            Assert.AreEqual("Webcam", product.GetProperty("name").GetString());
            Assert.AreEqual(7, product.GetProperty("stock").GetInt32());
        }
        finally
        {
            await Client.DeleteAsync($"/api/products/{id}");
        }
    }

    [TestMethod]
    public async Task RestockAddsUnits()
    {
        var id = await Create("Cable", 4);
        try
        {
            using var response = await Client.PostAsync($"/api/products/{id}/restock?units=6", null);
            var product = await response.Content.ReadFromJsonAsync<JsonElement>();
            Assert.AreEqual(10, product.GetProperty("stock").GetInt32());
        }
        finally
        {
            await Client.DeleteAsync($"/api/products/{id}");
        }
    }

    private static async Task<int> Create(string name, int stock)
    {
        using var response = await Client.PostAsJsonAsync("/api/products", new { name, stock });
        Assert.AreEqual(HttpStatusCode.Created, response.StatusCode);
        var product = await response.Content.ReadFromJsonAsync<JsonElement>();
        return product.GetProperty("id").GetInt32();
    }
}
