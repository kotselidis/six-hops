# Six Hops

**224,482 Wikipedia articles link themselves into a graph while you watch. Ask for something, and fly along the way the search takes to find it.**

![The way of a search through the graph](media/flight.jpg)

A vector database answers in less than a millisecond because it looks at almost nothing. This demo shows how. Each star is an article of the Simple English Wikipedia. Each line is a link that [JVector](https://github.com/datastax/jvector) made between two articles that mean similar things. Type a sentence, and the camera follows the search from star to star.

In 30 test questions, the search needed 4 to 17 hops (7 in the middle), looked at about 1,000 of the 224,482 articles, and found 287 of the 300 closest ones. The graph is a little different each time it is built, and so are these numbers.

## Run it

You need Java 25 and a GPU that TornadoVM supports.

With [JBang](https://www.jbang.dev), one line is enough, without cloning anything:

```bash
jbang hops@kotselidis/six-hops
```

Or clone this repository, and build, test and start it:

```bash
./run.sh
```

Then open http://localhost:8160. The first start downloads 746 MB from Hugging Face into `~/.cache/six-hops` and checks it. Later starts need no network. The demo ends when you close the page.

| Setting | What it does |
| --- | --- |
| `PORT=9000` | uses another port |
| `DATA=/some/folder` | keeps the downloads somewhere else |
| `KEEP=true` | keeps running when the page closes |
| `GPU_MEMORY=8GB` | how much GPU memory TornadoVM may use (4GB if not set) |

Java may use up to 6 GB of memory, and the GPU kernels use some more.

## Try this

- **Ask for something** that is not a title, such as "a painting that was stolen".
- **Click a star** to read it, then **Start from here** to begin the next search at that article, however far away it is.
- **Switch between CPU and GPU** at the top right. The stars set out again, and the panel shows how long each of the two needs.
- **Build it again** to watch the graph link itself once more.
- Drag to turn, scroll to come closer, press Escape to go home.

![The whole graph](media/graph.jpg)

## How it works

1. **Reading.** The articles come with 384 numbers each, made by the model all-MiniLM-L6-v2. The same model runs here with [jitNN](https://github.com/beestream-ai/jitNN) to turn your question into 384 numbers.
2. **Linking.** JVector builds its graph (HNSW-style floors, with few articles and long links at the top). The page draws the links as they are made.
3. **Moving.** A [TornadoVM](https://github.com/beehive-lab/TornadoVM) kernel pulls linked articles together and pushes others apart on the GPU, so topics form clusters. The place of a star is only for the picture. The search does not use it.
4. **Searching.** The search starts at the top floor and always goes on from the best article it knows. The list on the left is that way.
5. **Checking.** A second kernel compares the question with all articles on the GPU. The page tells you how many of the ten results are truly the closest.

The percentages are cosine similarity, not a chance of being right.

### What the switch changes

| Work | GPU | CPU |
| --- | --- | --- |
| Moving the stars | TornadoVM | plain Java on all cores |
| Comparing with all articles | TornadoVM | JVector's vector instructions on all cores |
| Reading your question | jitNN on the GPU | jitNN on the CPU |
| Linking the articles | CPU, or an NVIDIA GPU with jitJVector (see below) | CPU |
| Searching the graph | CPU | CPU |

The panel also shows how busy the computer is, once a second. These numbers are for the whole computer, not only for this demo, and your browser draws the stars on the GPU too. So the GPU is never idle, even when the switch is on CPU. The load of the GPU can be read on a Mac and with an NVIDIA driver. Elsewhere the panel shows a question mark.

## Linking on an NVIDIA GPU

On most computers JVector builds the graph on the CPU, and the page says so. With an NVIDIA GPU (Ampere or newer) on Linux, [jitJVector](https://github.com/beestream-ai/jitJVector) can build it on the GPU. It is not in Maven Central, so install it first:

```bash
git clone --recurse-submodules https://github.com/beestream-ai/jitJVector.git && cd jitJVector
mvn -Pgpu -pl jvector-multirelease,jvector-gpu -am install -DskipTests -Drat.skip=true
mvn install:install-file -Dfile=jvector-gpu/target/jvector-gpu-4.1.0-SNAPSHOT.jar -DgroupId=io.github.jbellis -DartifactId=jvector-gpu -Dversion=4.1.0-SNAPSHOT -Dpackaging=jar -DgeneratePom=true
```

Then build this demo with `./mvnw -Pnvidia package` and start it with `./run.sh`. It also needs cuVS 26.08. The links then appear all at once, not little by little.

**This has not been run on an NVIDIA GPU yet.** So far only the fallback is tested: with the jitJVector jars but without such a GPU, JVector links on the CPU.

## Where it was tested

On a MacBook with an M4 Pro and 48 GB, with Metal:

| | |
| --- | --- |
| Linking 224,482 articles, CPU | about 18 s |
| One search, JVector on the CPU | 0.3 ms (middle of 30 questions) |
| Comparing with all articles | GPU 2.0 ms, CPU 2.0 ms (middle of 30 questions) |
| Moving all stars for one picture | GPU 3 to 5 ms, CPU about 6 ms |

At this size, comparing everything is fast too, and the CPU of this Mac keeps up with its GPU. The graph pays off as the collection grows, because the search still looks at only a small part of it.

## Credits

- Articles and their numbers: [Supabase/wikipedia-en-embeddings](https://huggingface.co/datasets/Supabase/wikipedia-en-embeddings), tagged MIT. The text is from the Simple English Wikipedia, CC BY-SA.
- Model: [sentence-transformers/all-MiniLM-L6-v2](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2), Apache 2.0.
- [JVector](https://github.com/datastax/jvector), [TornadoVM](https://github.com/beehive-lab/TornadoVM), [jitNN](https://github.com/beestream-ai/jitNN), [Quarkus](https://quarkus.io).

The code is under the Apache License 2.0.
