using Microsoft.VisualStudio.TestTools.UnitTesting;

[assembly: DoNotParallelize]

namespace Exercise.Hidden;

[TestClass]
public sealed class AdditionTests
{
    [TestMethod]
    public void AddsTwoPositiveOperands() => Assert.AreEqual(5, Solution.Add(2, 3));

    [TestMethod]
    public void AddsNegativeOperands() => Assert.AreEqual(-5, Solution.Add(-2, -3));
}
