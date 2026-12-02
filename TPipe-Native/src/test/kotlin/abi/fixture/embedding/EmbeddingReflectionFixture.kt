package abi.fixture.embedding

data class EmbeddingReflectionFixture(
    val constructorItems: MutableList<String> = mutableListOf("constructor-source"),
)
{
    var bodyItems: MutableList<String> = mutableListOf("body-source")
}
