using System.Net;
using System.Text.Json;
using Microsoft.VisualStudio.TestTools.UnitTesting;

[assembly: DoNotParallelize]

namespace Exercise.Hidden;

/// <summary>Hidden HTTP tests: they only talk to the service at TPI_BASE_URL.</summary>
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
    public async Task SumAddsPositiveOperands() => Assert.AreEqual(5, await Sum(2, 3));

    [TestMethod]
    public async Task SumAddsNegativeOperands() => Assert.AreEqual(-5, await Sum(-2, -3));

    private static async Task<int> Sum(int a, int b)
    {
        using var response = await Client.GetAsync($"/api/sum?a={a}&b={b}");
        response.EnsureSuccessStatusCode();
        using var json = JsonDocument.Parse(await response.Content.ReadAsStringAsync());
        return json.RootElement.GetProperty("sum").GetInt32();
    }
}
