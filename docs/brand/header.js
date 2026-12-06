document.querySelectorAll(".card-header").forEach(header => {
	header.insertAdjacentHTML("afterbegin", '<img class="logo" src="../../icon.png" alt="">');
	header.insertAdjacentHTML("beforeend", `
		<svg class="path-line" viewBox="0 0 300 48">
			<rect class="start" x="20" y="28" width="14" height="14" pathLength="24"/>
			<polyline points="34,35 92,30 128,14 196,20 236,8 262,16"/>
			<rect class="target" x="262" y="9" width="14" height="14"/>
		</svg>`);
});

document.fonts.ready.then(() => {
	const size = document.body.getBoundingClientRect();
	document.body.dataset.size = `${Math.ceil(size.width)}x${Math.ceil(size.height)}`;
});
