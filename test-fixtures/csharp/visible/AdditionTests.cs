using Microsoft.VisualStudio.TestTools.UnitTesting;

[assembly: DoNotParallelize]

namespace Exercise.Visible;

[TestClass]
public sealed class AdditionTests
{
    [TestMethod]
    public void AddingZeroKeepsTheLeftOperand() => Assert.AreEqual(1, Solution.Add(1, 0));
}
