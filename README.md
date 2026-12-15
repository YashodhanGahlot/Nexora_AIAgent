# Nexora AI

**Intelligent customer support powered by Agentic AI, RAG and MCP.**

Nexora AI is an AI-powered e-commerce customer support system that combines Large Language Models, Retrieval-Augmented Generation and external tool integration to deliver context-aware, reliable and actionable responses.

Built with Spring AI, the project explores the engineering behind intelligent AI applications beyond conventional chatbots.

## Key Features

- **Retrieval-Augmented Generation (RAG)** — Retrieves relevant information from policy documents using semantic similarity search.
- **Model Context Protocol (MCP)** — Enables integration with external tools and resources.
- **Tool Calling** — Allows the AI to interact with external capabilities beyond text generation.
- **Input Guardrails** — Validates incoming user queries before processing.
- **Output Guardrails** — Validates AI-generated responses before delivery.
- **LLM Evaluation** — Evaluates generated responses to improve reliability.
- **Optimized Retrieval** — Improves the relevance of retrieved context.
- **Vector Search** — Enables semantic document retrieval through Pinecone.

## Tech Stack

| Technology | Purpose |
|---|---|
| Java | Core programming language |
| Spring Boot | Backend framework |
| Spring AI | AI orchestration and integration |
| Google Gemini | Large Language Model |
| Pinecone | Vector database |
| MCP | External tool and resource integration |
| Maven | Dependency management |
| Git & GitHub | Version control |

## System Architecture

```mermaid
flowchart TD
    A[User Query] --> B[Input Guardrails]
    B --> C[Spring AI Orchestration]
    C <--> D[RAG Pipeline]
    D <--> E[(Pinecone Vector DB)]
    C <--> F[MCP Server and Tools]
    C <--> G[Gemini LLM]
    C --> H[LLM Evaluation]
    H --> I[Output Guardrails]
    I --> J[Final Response]
```

## Use Cases

- Product return and refund assistance
- Shipping and delivery inquiries
- Order cancellation assistance
- Context-aware customer support
- Tool-assisted query resolution

## Getting Started

Clone the repository:

```bash
git clone https://github.com/YashodhanGahlot/Nexora_AIAgent.git
cd Nexora_AIAgent
```

Configure the required API credentials using environment variables or a local Spring configuration file.

For policy tools, start the standalone Nexora MCP server in a separate terminal.
If you built it in `~/NexoraMcpServer`, run

```bash
java -jar ~/NexoraMcpServer/target/nexora-mcp-server-1.0.0.jar
```

From the chatbot directory, run

```bash
./mvnw spring-boot:run
```

The chatbot connects to `http://127.0.0.1:8081/mcp` when it first needs a tool.
If the server is offline, the chatbot can still start. Policy questions receive
a fallback message until the server is available. Start the server and retry
the question without restarting the chatbot.

## Security

Sensitive credentials are excluded from version control. Input and output guardrails provide additional validation throughout the AI response lifecycle.

## Future Improvements

- Advanced agentic workflows
- Hybrid search and reranking
- Conversation memory
- AI observability and production tracing
- Automated evaluation pipelines
- Multi-agent orchestration

## About the Project

Nexora AI is an experimental project focused on exploring practical AI engineering, agentic systems, intelligent retrieval and backend architecture.

The primary focus is not simply integrating an LLM, but engineering a reliable system around it.

---

**Developed by [Yashodhan Gahlot](https://github.com/YashodhanGahlot)**
